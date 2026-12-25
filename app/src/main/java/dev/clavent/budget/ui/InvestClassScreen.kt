package dev.clavent.budget.ui

import androidx.compose.foundation.clickable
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
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.invest.AssetClass
import dev.clavent.invest.AssetView
import dev.clavent.invest.InvestFormat
import dev.clavent.invest.label
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.math.BigDecimal
import java.time.LocalDate
import java.time.format.DateTimeFormatter

internal val PRICE_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("dd.MM HH:mm")

/** One class: totals, share against target, its notes, its assets and a manual trade form. */
@Composable
fun InvestClassScreen(
    app: ClaventApp,
    cls: AssetClass,
    onBack: () -> Unit,
    onOpenAsset: (Long) -> Unit,
) {
    val view by rememberPortfolio(app)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var adding by rememberSaveable { mutableStateOf(false) }
    val c = Cp.colors
    val v = view ?: return
    val cv = v.classes.firstOrNull { it.cls == cls }
    val assets = cv?.assets.orEmpty()
    val open = (cv?.valueTry ?: BigDecimal.ZERO).subtract(cv?.costTry ?: BigDecimal.ZERO)
    val unknown = cv?.unknown == true
    val share = InvestFormat.pct(cv?.share ?: 0.0).removePrefix("+")
    Column(Modifier.fillMaxSize()) {
        InvestHeader(cls.label(context), onBack) {
            askAssistant(
                context,
                context.getString(
                    R.string.invest_ask_class_prompt,
                    cls.label(context),
                    if (unknown) context.getString(R.string.invest_no_value) else InvestFormat.tl(cv?.valueTry ?: BigDecimal.ZERO),
                    if (unknown) context.getString(R.string.invest_no_value) else InvestFormat.tl(open),
                    share,
                ),
            )
        }
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = Space.page).padding(bottom = 96.dp),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            InvestCard(Modifier.fillMaxWidth()) {
                Text(
                    if (unknown) stringResource(R.string.invest_no_value) else shownTl(cv?.valueTry ?: BigDecimal.ZERO),
                    style = MaterialTheme.typography.headlineMedium,
                    color = c.labelPrimary,
                )
                if (cv?.partial == true) {
                    Text(stringResource(R.string.invest_partial_value), style = MaterialTheme.typography.bodySmall, color = c.warn)
                }
                if (!unknown) {
                    Fact(R.string.invest_cost, shownTl(cv?.costTry ?: BigDecimal.ZERO))
                    Fact(R.string.invest_pl, "${shownTl(open)} (${InvestFormat.pct(percent(open, cv?.costTry ?: BigDecimal.ZERO))})", plColor(open))
                }
                Fact(R.string.invest_realized, shownTl(assets.fold(BigDecimal.ZERO) { a, x -> a.add(x.realizedTry ?: BigDecimal.ZERO) }))
                Fact(
                    R.string.invest_share,
                    cv?.target?.let { stringResource(R.string.invest_target_of, share, it) } ?: stringResource(R.string.invest_no_target, share),
                    if (InvestFormat.deviationFlag(cv?.deviation)) c.warn else c.labelPrimary,
                )
                assets.mapNotNull { it.lastPrice }.maxByOrNull { it.at }?.let {
                    Fact(R.string.invest_last, stringResource(R.string.invest_price_at, it.at.format(PRICE_TIME), it.source))
                }
            }
            v.notes.filter { it.scope == cls.name }.forEach { n ->
                NoteCard(
                    n.text,
                    onWhatNow = { askAssistant(context, context.getString(R.string.invest_note_prompt, n.text)) },
                    onLater = { scope.launch(Dispatchers.IO) { app.invest.hideNote(n.id, LocalDate.now()) } },
                )
            }
            if (assets.isNotEmpty()) {
                InvestCard(Modifier.fillMaxWidth()) {
                    assets.forEachIndexed { i, a ->
                        if (i > 0) HorizontalDivider(color = c.border)
                        AssetLine(a) { onOpenAsset(a.asset.id) }
                    }
                }
            }
            if (cls != AssetClass.DEPOSIT) {
                CpButton(stringResource(R.string.invest_add_trade), { adding = true }, Modifier.fillMaxWidth(), primary = false)
            }
        }
    }
    if (adding) {
        TradeSheet(app.invest, cls, assets.map { it.asset.symbol }, fixedSymbol = null, onDone = { adding = false })
    }
}

@Composable
private fun AssetLine(
    a: AssetView,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    val pl = a.valueTry?.subtract(a.costTry)
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = Space.sm), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(a.asset.symbol, style = MaterialTheme.typography.titleSmall, color = c.labelPrimary)
            val sub = a.deposit?.bank ?: "${shownQty(a.holding.quantity)} · ${a.asset.name}"
            Text(sub, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text(a.valueTry?.let { shownTl(it) } ?: stringResource(R.string.invest_no_value), style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
            when {
                a.stale -> Text(stringResource(R.string.invest_stale), style = MaterialTheme.typography.labelSmall, color = c.warn)
                pl != null -> Text(InvestFormat.pct(percent(pl, a.costTry)), style = MaterialTheme.typography.bodySmall, color = plColor(pl))
            }
        }
    }
}

/** Back arrow, title and "Ask the assistant" on the right. */
@Composable
internal fun InvestHeader(
    title: String,
    onBack: () -> Unit,
    onAsk: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().padding(horizontal = Space.sm), verticalAlignment = Alignment.CenterVertically) {
        CpIconButton(CpIcons.ArrowBack, stringResource(R.string.invest_back), onBack)
        Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, color = Cp.colors.labelPrimary)
        TextButton(onAsk) { Text(stringResource(R.string.invest_ask)) }
    }
}

@Composable
internal fun Fact(
    label: Int,
    value: String,
    color: Color = Cp.colors.labelPrimary,
) {
    Row(Modifier.fillMaxWidth()) {
        Text(stringResource(label), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        Text(value, style = MaterialTheme.typography.bodyMedium, color = color)
    }
}
