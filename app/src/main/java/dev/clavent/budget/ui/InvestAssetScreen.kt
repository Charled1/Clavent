package dev.clavent.budget.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.Money
import dev.clavent.invest.AssetClass
import dev.clavent.invest.AssetView
import dev.clavent.invest.InvestFormat
import dev.clavent.invest.InvestMath
import dev.clavent.invest.db.PriceOrigin
import dev.clavent.invest.db.PriceRow
import dev.clavent.invest.db.TradeRow
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val DAY: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM.yyyy")

/** One asset: value, cost, a 30-day line, where the price came from, its trades; a deposit shows its terms instead. */
@Composable
fun InvestAssetScreen(
    app: ClaventApp,
    assetId: Long,
    onBack: () -> Unit,
) {
    val view by rememberPortfolio(app)
    val detail by produceState<Pair<List<TradeRow>, List<PriceRow>>?>(null, assetId) {
        app.invest.observe().collect {
            value = withContext(Dispatchers.IO) { app.invest.trades(assetId) to app.invest.history(assetId, 30) }
        }
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var adding by rememberSaveable { mutableStateOf(false) }
    val c = Cp.colors
    val v = view ?: return
    val a = v.classes.flatMap { it.assets }.firstOrNull { it.asset.id == assetId }
    if (a == null) {
        // Archived (sold out or closed) assets leave the view; go back rather than show an empty page.
        LaunchedEffect(assetId) { onBack() }
        return
    }
    val pl = a.valueTry?.subtract(a.costTry)
    val title = if (a.asset.name.isBlank() || a.asset.name == a.asset.symbol) a.asset.symbol else "${a.asset.symbol} · ${a.asset.name}"
    Column(Modifier.fillMaxSize()) {
        InvestHeader(title, onBack) {
            val d = a.deposit
            if (d != null) {
                askAssistant(
                    context,
                    context.getString(
                        R.string.invest_ask_deposit_prompt,
                        a.asset.symbol,
                        d.bank,
                        InvestFormat.tl(d.principal),
                        InvestFormat.pct(d.annualRate.toDouble()).removePrefix("+"),
                        d.end.format(DAY),
                        InvestFormat.tl(InvestMath.depositMaturity(d)),
                    ),
                )
                return@InvestHeader
            }
            askAssistant(
                context,
                context.getString(
                    R.string.invest_ask_asset_prompt,
                    a.asset.symbol,
                    InvestFormat.qty(a.holding.quantity),
                    InvestFormat.price(a.holding.avgCost),
                    a.lastPrice?.let { "${InvestFormat.price(it.price)} ${it.currency}" } ?: context.getString(R.string.invest_no_value),
                    pl?.let { InvestFormat.tl(it) } ?: context.getString(R.string.invest_no_value),
                ),
            )
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            InvestCard(Modifier.fillMaxWidth()) {
                Text(a.valueTry?.let { shownTl(it) } ?: stringResource(R.string.invest_no_value), style = MaterialTheme.typography.headlineMedium, color = c.labelPrimary)
                if (a.deposit == null) {
                    Fact(R.string.invest_quantity, shownQty(a.holding.quantity))
                    Fact(R.string.invest_avg_cost, InvestFormat.price(a.holding.avgCost))
                    // Without a lira value the model keeps the cost out of the totals; here the trade currency still tells it.
                    val cost = if (a.valueTry == null) money(a.holding.quantity.multiply(a.holding.avgCost), a.asset.currency) else shownTl(a.costTry)
                    Fact(R.string.invest_cost, cost)
                    if (pl != null) Fact(R.string.invest_pl, "${shownTl(pl)} (${InvestFormat.pct(percent(pl, a.costTry))})", plColor(pl))
                    Fact(R.string.invest_realized, money(a.realizedTry ?: a.holding.realized, if (a.realizedTry != null) Money.code else a.asset.currency))
                    a.lastPrice?.let { p ->
                        Fact(R.string.invest_last, "${InvestFormat.price(p.price)} ${p.currency}")
                        Text(
                            stringResource(R.string.invest_price_at, p.at.format(PRICE_TIME), sourceLabel(a, p)),
                            style = MaterialTheme.typography.bodySmall,
                            color = if (a.stale) c.warn else c.labelTertiary,
                        )
                    }
                    PriceSpark(detail?.second.orEmpty().map { it.price }, Modifier.padding(top = Space.sm))
                } else {
                    DepositFacts(a)
                }
            }
            v.notes.filter { it.scope == "asset:$assetId" }.forEach { n ->
                NoteCard(
                    n.text,
                    onWhatNow = { askAssistant(context, context.getString(R.string.invest_note_prompt, n.text)) },
                    onLater = { scope.launch(Dispatchers.IO) { app.invest.hideNote(n.id, LocalDate.now()) } },
                )
            }
            if (a.deposit == null) {
                Text(stringResource(R.string.invest_trades), style = MaterialTheme.typography.titleSmall, color = c.labelSecondary)
                TradeList(detail?.first.orEmpty(), a.asset.currency)
                CpButton(stringResource(R.string.invest_add_trade), { adding = true }, Modifier.fillMaxWidth(), primary = false)
            }
        }
    }
    if (adding) {
        TradeSheet(app.invest, a.asset.cls, emptyList(), fixedSymbol = a.asset.symbol, onDone = { adding = false })
    }
}

@Composable
private fun sourceLabel(
    a: AssetView,
    p: PriceRow,
): String {
    val parts = mutableListOf(p.source)
    if (a.asset.cls == AssetClass.GOLD && a.asset.symbol in setOf("GRAM", "CEYREK")) parts += stringResource(R.string.invest_from_ounce)
    if (p.origin == PriceOrigin.AGENT_WEB) parts += stringResource(R.string.invest_agent_web)
    if (a.stale) parts += stringResource(R.string.invest_stale)
    return parts.joinToString(" · ")
}

@Composable
private fun DepositFacts(a: AssetView) {
    val d = a.deposit ?: return
    Fact(R.string.invest_deposit_principal, shownTl(d.principal))
    Fact(R.string.invest_deposit_rate, InvestFormat.pct(d.annualRate.toDouble()).removePrefix("+"))
    Fact(R.string.invest_deposit_period, "${d.start.format(DAY)} – ${d.end.format(DAY)}")
    Fact(R.string.invest_deposit_bank, d.bank)
    a.valueTry?.let { Fact(R.string.invest_deposit_accrued, shownTl(it)) }
    Fact(R.string.invest_deposit_maturity, shownTl(InvestMath.depositMaturity(d)))
}

/** Newest first; a sell also shows the profit it realized against the average cost at that moment. */
@Composable
private fun TradeList(
    trades: List<TradeRow>,
    currency: String,
) {
    val c = Cp.colors
    if (trades.isEmpty()) {
        Text(stringResource(R.string.invest_no_trades), style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        return
    }
    val realized = realizedPerTrade(trades)
    InvestCard(Modifier.fillMaxWidth()) {
        trades.forEachIndexed { i, t ->
            if (i > 0) HorizontalDivider(color = c.border)
            Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        stringResource(if (t.side == TradeSide.BUY) R.string.invest_buy else R.string.invest_sell) + " · " + t.date.format(DAY),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.labelPrimary,
                    )
                    Text(stringResource(sourceRes(t.source)), style = MaterialTheme.typography.labelSmall, color = c.labelTertiary)
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        stringResource(R.string.invest_trade_line, shownQty(t.quantity), InvestFormat.price(t.price)),
                        style = MaterialTheme.typography.bodyMedium,
                        color = c.labelPrimary,
                    )
                    realized[t.id]?.let {
                        Text(stringResource(R.string.invest_realized_line, money(it, currency)), style = MaterialTheme.typography.bodySmall, color = plColor(it))
                    }
                }
            }
        }
    }
}

/** Realized gain of each sell, by replaying the trades oldest first. [trades] is newest first. */
internal fun realizedPerTrade(trades: List<TradeRow>): Map<Long, BigDecimal> {
    val ordered = trades.reversed()
    val out = mutableMapOf<Long, BigDecimal>()
    var before = BigDecimal.ZERO
    ordered.forEachIndexed { i, t ->
        val after = InvestMath.holding(ordered.subList(0, i + 1), t.date.year).realized
        if (t.side == TradeSide.SELL) out[t.id] = after.subtract(before)
        before = after
    }
    return out
}

/** TRY amounts as whole lira; other currencies with their code (a crypto gain is in USD). */
@Composable
internal fun money(
    v: BigDecimal,
    currency: String,
): String =
    if (currency == Money.code) {
        shownTl(v)
    } else if (LocalHideAmounts.current) {
        MainMoneyLabels.MASK
    } else {
        "${InvestFormat.price(v)} $currency"
    }

private fun sourceRes(s: TradeSource): Int =
    when (s) {
        TradeSource.CHAT -> R.string.invest_src_chat
        TradeSource.BUDGET -> R.string.invest_src_budget
        TradeSource.MANUAL -> R.string.invest_src_manual
        TradeSource.OPENING -> R.string.invest_src_opening
    }
