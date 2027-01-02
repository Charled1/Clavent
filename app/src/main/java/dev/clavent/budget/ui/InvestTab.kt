package dev.clavent.budget.ui

import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.Money
import dev.clavent.budget.db.EntryRow
import dev.clavent.invest.AssetClass
import dev.clavent.invest.ClassView
import dev.clavent.invest.InvestMath
import dev.clavent.invest.PortfolioView
import dev.clavent.invest.WriteResult
import dev.clavent.invest.db.AssetRow
import dev.clavent.invest.db.DepositRow
import dev.clavent.invest.db.PriceRow
import dev.clavent.invest.db.TradeRow
import dev.clavent.invest.label
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.SayAsk
import dev.clavent.ui.theme.SayDialog
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.math.roundToInt

/** Owns the repository reads, trade sheet and actions for the stateless overview. */
@Composable
fun InvestTab(
    app: ClaventApp,
    onOpenClass: (AssetClass) -> Unit,
    onOpenAsset: (Long) -> Unit,
) {
    val view by rememberPortfolio(app)
    val v = view ?: return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    // + adds an asset here; deposits stay with the assistant (no deposit form on screen).
    var picking by remember { mutableStateOf(false) }
    var addTo by remember { mutableStateOf<AssetClass?>(null) }
    var period by rememberSaveable { mutableStateOf(InvestPeriod.M1) }
    var target by remember { mutableStateOf<ClassView?>(null) }
    var refreshing by remember { mutableStateOf(false) }
    val chartPoints by produceState(emptyList<InvestmentPoint>(), period, v) {
        value = emptyList()
        value =
            withContext(Dispatchers.IO) {
                runCatching {
                    val repo = app.invest
                    val now = LocalDateTime.now()
                    val assets = repo.assets()
                    val cash = repo.cashFunds().let { funds -> assets.filter(funds::hides).map { it.id }.toSet() }
                    recordedHistory(
                        assets, repo.allTrades().filter { it.assetId !in cash }, repo.deposits(),
                        assets.flatMap { repo.history(it.id, period.days, now) }.filter { it.at <= now },
                    )
                }.getOrDefault(emptyList())
            }
    }
    target?.let { cls ->
        TargetDialog(cls, { target = null }) { percent ->
            scope.launch {
                val ok =
                    withContext(Dispatchers.IO) {
                        runCatching { app.invest.setTarget(cls.cls, percent) is WriteResult.Ok }.getOrDefault(false)
                    }
                if (ok) target = null else Toast.makeText(context, R.string.budget_write_failed_db, Toast.LENGTH_SHORT).show()
            }
        }
    }
    investContent(
        view = v,
        period = period,
        onPeriod = { period = it },
        chartPoints = chartPoints,
        actions =
            InvestActions(
                onAddAsset = { picking = true },
                onOpenClass = onOpenClass,
                onTarget = { target = it },
                refreshing = refreshing,
                onRefresh = {
                    refreshing = true
                    scope.launch {
                        val result =
                            withContext(Dispatchers.IO) {
                                runCatching { app.priceUpdater.tick(LocalDateTime.now()) }.getOrNull()
                            }
                        refreshing = false
                        val message =
                            when {
                                result == null || result.failedSources.isNotEmpty() -> R.string.iv_failed
                                result.updated == 0 -> R.string.iv_current
                                else -> null
                            }
                        if (message != null) Toast.makeText(context, message, Toast.LENGTH_SHORT).show()
                    }
                },
                onOpenAsset = onOpenAsset,
                onPending = { entry -> askPending(context, entry) },
                onNoteNow = { note ->
                    askAssistant(context, context.getString(R.string.invest_note_prompt, note.text))
                },
                onNoteLater = { note ->
                    scope.launch(Dispatchers.IO) { app.invest.hideNote(note.id, LocalDate.now()) }
                },
                onDeviationChat = { cls -> askDeviation(context, cls) },
            ),
    )
    if (picking) {
        assetPickDialog(
            onPick = { cls ->
                picking = false
                addTo = cls
            },
            onDismiss = { picking = false },
        )
    }
    addTo?.let { cls ->
        val symbols = v.classes.firstOrNull { it.cls == cls }?.assets.orEmpty().map { it.asset.symbol }
        TradeSheet(app.invest, cls, symbols, fixedSymbol = null, onDone = { addTo = null })
    }
}

/** Which kind of asset to add (deposits excluded: they stay with the assistant). */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun assetPickDialog(
    onPick: (AssetClass) -> Unit,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.invest_pick_class)) },
        text = {
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                AssetClass.entries.filter { it != AssetClass.DEPOSIT }.forEach { cls ->
                    CpChip(cls.label(context), { onPick(cls) })
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onDismiss) { Text(stringResource(android.R.string.cancel)) }
        },
    )
}

@Composable
private fun TargetDialog(
    cls: ClassView,
    dismiss: () -> Unit,
    save: (Int?) -> Unit,
) {
    fun percent(text: String) = text.trim().toIntOrNull()?.takeIf { it in 0..100 }
    val title = stringResource(R.string.iv_edit, cls.cls.label(LocalContext.current))
    val ask =
        SayAsk(
            title,
            stringResource(R.string.number_range, 0, 100),
            stringResource(R.string.iv_save),
            cls.target?.toString().orEmpty(),
            note = if (cls.target != null) stringResource(R.string.iv_clear) else null,
            keyboard = KeyboardOptions(keyboardType = KeyboardType.Number),
        )
    // An emptied box takes the target away.
    SayDialog(ask, dismiss, ready = { percent(it) != null || (it.isBlank() && cls.target != null) }) {
        save(percent(it))
        null
    }
}

data class InvestmentPoint(val day: LocalDate, val cost: BigDecimal, val value: BigDecimal)

/**
 * Rebuild end-of-day holdings, including since-sold assets, from the trades known on that date.
 * Quotes and exchange rates must belong to that day. Closed deposits have no recorded close date,
 * so dates that might include one cannot give a reliable total.
 */
internal fun recordedHistory(
    assets: List<AssetRow>,
    trades: List<TradeRow>,
    deposits: List<DepositRow>,
    prices: List<PriceRow>,
): List<InvestmentPoint> {
    val tradesByAsset = trades.groupBy { it.assetId }
    val rates = assets.firstOrNull { it.symbol == PortfolioView.USDTRY && it.cls == AssetClass.COMMODITY }
    val byId = assets.associateBy { it.id }
    return prices.groupBy { it.at.toLocalDate() }.toSortedMap().mapNotNull { (day, rows) ->
        if (deposits.any { it.closed && day >= it.start && day <= it.end }) return@mapNotNull null
        val quotes = rows.sortedBy { it.at }.associateBy { it.assetId }
        val rate = quotes[rates?.id]?.takeIf { it.currency == Money.code && it.price.signum() > 0 }?.price
        var cost = BigDecimal.ZERO
        var value = BigDecimal.ZERO
        for ((id, history) in tradesByAsset) {
            val holding = InvestMath.holding(history.filter { it.date <= day }, day.year)
            if (holding.quantity.signum() <= 0) continue
            val asset = byId[id] ?: return@mapNotNull null
            val quote = quotes[id]?.takeIf { it.price.signum() > 0 } ?: return@mapNotNull null
            cost += InvestMath.toTry(holding.quantity * holding.avgCost, asset.currency, rate) ?: return@mapNotNull null
            value += InvestMath.toTry(holding.quantity * quote.price, quote.currency, rate) ?: return@mapNotNull null
        }
        deposits.filter { !it.closed && it.start <= day }.forEach {
            cost += it.principal
            value += InvestMath.depositValue(it, day)
        }
        if (value.signum() > 0) InvestmentPoint(day, cost, value) else null
    }
}

/** The pending-entry card's chat: offer the assistant the budget record to add to the portfolio. */
private fun askPending(
    context: Context,
    entry: EntryRow,
) = askAssistant(
    context,
    context.getString(R.string.invest_pending_prompt, entry.date.toString(), Money.full(entry.amount), entry.id),
)

/** The deviation suggestion's chat: the class, its share and its target, honestly worded. */
private fun askDeviation(
    context: Context,
    cls: ClassView,
) = askAssistant(
    context,
    context.getString(
        R.string.invest_v2_deviation_prompt,
        cls.cls.label(context),
        cls.share.roundToInt().toString(),
        cls.target ?: 0,
    ),
)

/** Profit as a percentage of cost; zero cost gives zero, never a division by zero. */
internal fun percent(
    pl: BigDecimal,
    cost: BigDecimal,
): Double = if (cost.signum() == 0) 0.0 else pl.divide(cost, MathContext.DECIMAL64).toDouble() * 100
