package dev.clavent.budget.ui

import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.Money
import dev.clavent.budget.db.EntryRow
import dev.clavent.invest.AssetClass
import dev.clavent.invest.AssetView
import dev.clavent.invest.ClassView
import dev.clavent.invest.PortfolioView
import dev.clavent.invest.db.NoteRow
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSegmented
import dev.clavent.ui.theme.Space
import java.math.BigDecimal
import java.math.MathContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

private const val MAX_CHART_POINTS = 120
private const val NOTES_SHOWN = 3
private const val WEEK_DAYS = 7
private const val MONTH_DAYS = 30
private const val YEAR_DAYS = 365
private const val ALL_DAYS = YEAR_DAYS * 10

/** Period chips of the 2.0 Yatırım header (Stitch 19): the price-history window in days. */
enum class InvestPeriod(
    val days: Int,
    @StringRes val labelRes: Int,
) {
    D1(1, R.string.invest_period_d1),
    W1(WEEK_DAYS, R.string.invest_period_w1),
    M1(MONTH_DAYS, R.string.invest_period_m1),
    Y1(YEAR_DAYS, R.string.invest_period_y1),
    ALL(ALL_DAYS, R.string.invest_period_all),
}

/** One holding's recorded prices for the portfolio chart; the caller converts quantity × price to lira. */
data class SeriesInput(
    val quantity: BigDecimal,
    val currency: String,
    val points: List<Pair<LocalDateTime, BigDecimal>>,
)

/** Everything the overview's cards hand back to the tab wrapper (dialogs, chat, navigation live there). */
data class InvestActions(
    val onAddAsset: () -> Unit,
    val onOpenClass: (AssetClass) -> Unit,
    val onOpenAsset: (Long) -> Unit,
    val onPending: (EntryRow) -> Unit,
    val onNoteNow: (NoteRow) -> Unit,
    val onNoteLater: (NoteRow) -> Unit,
    val onDeviationChat: (ClassView) -> Unit,
    val onTarget: (ClassView) -> Unit = {},
    val onRefresh: () -> Unit = {},
    val refreshing: Boolean = false,
)

/**
 * Portfolio value across the union of all price timestamps: each asset contributes its latest known price (forward-filled)
 * times its current quantity, converted to lira ([usdTry] null skips USD assets), plus the constant [constantTry]
 * (deposits, which have no price series). Empty when no asset has any recorded price.
 */
internal fun portfolioPoints(
    inputs: List<SeriesInput>,
    constantTry: BigDecimal,
    usdTry: BigDecimal?,
    maxPoints: Int = MAX_CHART_POINTS,
): List<BigDecimal> {
    val mc = MathContext.DECIMAL64
    val prepared =
        inputs.mapNotNull { input ->
            val rate =
                when (input.currency) {
                    Money.code -> BigDecimal.ONE
                    "USD" -> usdTry ?: return@mapNotNull null
                    else -> return@mapNotNull null
                }
            if (input.quantity.signum() == 0 || input.points.isEmpty()) {
                null
            } else {
                input.points
                    .map { (date, price) -> date to input.quantity.multiply(price, mc).multiply(rate, mc) }
                    .sortedBy { it.first }
            }
        }
    if (prepared.isEmpty()) return emptyList()
    // Comparing a partial opening basket with a full closing basket would invent a gain.
    val commonStart = prepared.maxOf { it.first().first }
    val allDates = prepared.flatMap { series -> series.map { it.first } }.filter { it >= commonStart }.distinct().sorted()
    val stride = maxOf(1, (allDates.size + maxPoints - 1) / maxPoints)
    val picked = allDates.filterIndexed { index, _ -> index % stride == 0 }
    val dates = if (picked.last() == allDates.last()) picked else picked + allDates.last()
    return dates.map { date ->
        prepared.fold(constantTry) { acc, series ->
            acc.add(series.lastOrNull { !it.first.isAfter(date) }?.second ?: BigDecimal.ZERO)
        }
    }
}

/**
 * Change between the first and last recorded portfolio points, in percent; null while the line has fewer
 * than two points or starts at zero.
 */
internal fun periodChangePct(points: List<BigDecimal>): Double? {
    val first = points.firstOrNull()
    val last = points.lastOrNull()
    val result: Double? =
        when {
            first == null || last == null -> null
            points.size < 2 || first.signum() <= 0 -> null
            else -> last.subtract(first).divide(first, MathContext.DECIMAL64).toDouble() * PERCENT_FACTOR
        }
    return result
}

private const val PERCENT_FACTOR = 100.0

internal sealed interface InvestmentReason {
    data class Gain(val name: String) : InvestmentReason

    data class Loss(val name: String) : InvestmentReason

    data object Even : InvestmentReason

    data object Unknown : InvestmentReason
}

internal fun investmentReason(
    changes: List<Pair<String, BigDecimal>>,
    partial: Boolean,
): InvestmentReason {
    if (partial || changes.isEmpty()) return InvestmentReason.Unknown
    return when (changes.sumOf { it.second }.signum()) {
        1 -> InvestmentReason.Gain(changes.maxBy { it.second }.first)
        -1 -> InvestmentReason.Loss(changes.minBy { it.second }.first)
        else -> InvestmentReason.Even
    }
}

@Composable
internal fun investmentAmount(
    amount: BigDecimal,
    signed: Boolean = false,
): String {
    val plus = if (signed && amount.signum() > 0 && !LocalHideAmounts.current) "+" else ""
    return plus + shownTl(amount).replace(' ', '\u00a0')
}

@Composable
private fun InvestHeading(title: String) {
    Text(
        title,
        Modifier.padding(top = Space.md).semantics { heading() },
        style = MaterialTheme.typography.titleLarge,
        color = Cp.colors.labelPrimary,
    )
}

@Composable
private fun InvestNote(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
}

@Composable
fun investContent(
    view: PortfolioView,
    period: InvestPeriod,
    onPeriod: (InvestPeriod) -> Unit,
    chartPoints: List<InvestmentPoint>,
    actions: InvestActions,
) {
    val c = Cp.colors
    val assets = view.classes.flatMap { it.assets }
    val locale = LocalConfiguration.current.locales[0]
    val date = DateTimeFormatter.ofPattern("d MMMM yyyy", locale)
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState())
            .padding(start = Space.page, end = Space.page, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            if (assets.isEmpty()) {
                Text(stringResource(R.string.invest_empty), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.titleLarge, color = c.labelPrimary)
            } else {
                Total(view, Modifier.weight(1f))
            }
            CpIconButton(CpIcons.Plus, stringResource(R.string.invest_add_asset), actions.onAddAsset, container = c.bgModule, visibleSize = 40.dp)
        }
        if (assets.isNotEmpty()) {
            when (val reason = investmentReason(assets.mapNotNull { a -> a.change?.let { a.displayName to it } }, view.incompleteValue)) {
                is InvestmentReason.Gain -> InvestNote(stringResource(R.string.iv_gain, reason.name))
                is InvestmentReason.Loss -> InvestNote(stringResource(R.string.iv_loss, reason.name))
                InvestmentReason.Even -> InvestNote(stringResource(R.string.iv_even))
                InvestmentReason.Unknown -> Unit
            }
        }
        // What waits for the user comes before what is only to be read.
        view.notes.take(NOTES_SHOWN).forEach { note ->
            NoteCard(
                if (LocalHideAmounts.current) stringResource(R.string.iv_hidden_note) else note.text,
                onWhatNow = { actions.onNoteNow(note) },
                onLater = { actions.onNoteLater(note) },
            )
        }
        view.pendingEntries.forEach { entry ->
            InvestCard(Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.iv_pending, moveAmount(entry.amount)), style = MaterialTheme.typography.titleMedium, color = c.labelPrimary)
                InvestNote(stringResource(R.string.iv_pending_note, entry.date.format(date)))
                CpButton(stringResource(R.string.iv_pick), { actions.onPending(entry) })
            }
        }
        if (assets.isNotEmpty()) {
            InvestHeading(stringResource(R.string.iv_bars))
            GainBars(assets, actions.onOpenAsset)
            if (assets.any { it.deposit?.net == false }) InvestNote(stringResource(R.string.iv_gross))
        }
        CashNote(view)
        if (assets.isNotEmpty()) {
            val latest = assets.mapNotNull { it.lastPrice?.at }.maxOrNull()
            if (latest != null) InvestNote(stringResource(R.string.iv_prices, latest.format(DateTimeFormatter.ofPattern("d MMM yyyy HH:mm", locale))))
            if (assets.any { it.stale }) InvestNote(stringResource(R.string.iv_stale))
            TextButton(actions.onRefresh, enabled = !actions.refreshing) { Text(stringResource(R.string.iv_refresh), color = c.accentText) }
            Fold(stringResource(R.string.iv_fold_time)) { Past(assets, chartPoints, period, onPeriod, date) }
        }
        if (view.classes.isNotEmpty()) {
            Fold(stringResource(R.string.iv_mix)) {
                InvestNote(stringResource(R.string.iv_guide))
                Allocation(view, actions)
            }
        }
    }
}

/** What it is all worth now and what that is made of; a holding without a price is named, not hidden behind "unknown". */
@Composable
private fun Total(
    view: PortfolioView,
    modifier: Modifier,
) {
    val c = Cp.colors
    val unpriced = view.classes.flatMap { it.assets }.filter { it.valueTry == null }
    Column(modifier.padding(end = Space.sm)) {
        Text(stringResource(R.string.iv_total), style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
        Text(
            if (view.unknownValue) stringResource(R.string.iv_missing) else investmentAmount(view.totalTry),
            Modifier.semantics { heading() },
            style = MaterialTheme.typography.headlineLarge,
            color = c.labelPrimary,
        )
        if (!view.unknownValue) {
            InvestNote(stringResource(R.string.iv_made, investmentAmount(view.costTry), investmentAmount(view.totalTry - view.costTry, signed = true)))
        }
        if (unpriced.isNotEmpty()) InvestNote(stringResource(R.string.iv_without, unpriced.joinToString { it.displayName }))
        if (view.realizedThisYear.signum() != 0) {
            InvestNote(stringResource(R.string.iv_year, investmentAmount(view.realizedThisYear, signed = true)))
        }
    }
}

@Composable
private fun Past(
    assets: List<AssetView>,
    chartPoints: List<InvestmentPoint>,
    period: InvestPeriod,
    onPeriod: (InvestPeriod) -> Unit,
    date: DateTimeFormatter,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        CpSegmented(InvestPeriod.entries.map { stringResource(it.labelRes) }, period.ordinal, { onPeriod(InvestPeriod.entries[it]) })
        if (chartPoints.size > 1) {
            HistoryChart(chartPoints)
        } else {
            val day = chartPoints.singleOrNull()?.day
            val firstQuote = assets.mapNotNull { it.lastPrice?.at?.toLocalDate() ?: it.deposit?.start }.minOrNull()
            InvestNote(
                when {
                    day != null -> stringResource(R.string.iv_since, day.format(date))
                    firstQuote != null -> stringResource(R.string.iv_known, firstQuote.format(date))
                    else -> stringResource(R.string.iv_no_history)
                },
            )
        }
    }
}

/** Funds left out of this page must not look lost: where their money is counted, in one line. */
@Composable
private fun CashNote(view: PortfolioView) {
    val (own, loose) = view.cash.partition { it.asset.symbol == view.pocket }
    if (own.isNotEmpty()) InvestNote(stringResource(R.string.iv_cash, own.joinToString { it.asset.symbol }))
    if (loose.isNotEmpty()) {
        val names = loose.map { a -> a.asset.symbol + a.valueTry?.let { " (" + investmentAmount(it) + ")" }.orEmpty() }
        InvestNote(stringResource(R.string.iv_cash_loose, names.joinToString()))
    }
}

@Composable
private fun HistoryChart(points: List<InvestmentPoint>) {
    val c = Cp.colors
    val format = DateTimeFormatter.ofPattern("d MMM yy", LocalConfiguration.current.locales[0])
    val first = points.first()
    val last = points.last()
    val low = points.minOf { minOf(it.cost, it.value) }.toDouble()
    val high = points.maxOf { maxOf(it.cost, it.value) }.toDouble()
    val days = (last.day.toEpochDay() - first.day.toEpochDay()).coerceAtLeast(1)
    val values =
        listOf(first, last).map { point ->
            stringResource(R.string.iv_point, point.day.format(format), investmentAmount(point.cost), investmentAmount(point.value))
        }.joinToString(". ")
    InvestNote(stringResource(R.string.iv_line))
    Canvas(Modifier.fillMaxWidth().height(140.dp).semantics { contentDescription = values }) {
        fun x(p: InvestmentPoint) = axis(p.day.toEpochDay(), days, size.width - 4.dp.toPx(), 4.dp.toPx(), first.day.toEpochDay())

        fun y(v: BigDecimal) = axis(v, high - low, 6.dp.toPx(), size.height - 6.dp.toPx(), low)
        points.forEachIndexed { index, p ->
            val previous = points.getOrNull(index - 1)
            if (previous != null && previous.day.plusDays(1) == p.day) {
                val corner = Offset(x(p), y(previous.cost))
                drawLine(c.labelTertiary, Offset(x(previous), y(previous.cost)), corner, 2.dp.toPx())
                drawLine(c.labelTertiary, corner, Offset(x(p), y(p.cost)), 2.dp.toPx())
                drawLine(c.accent, Offset(x(previous), y(previous.value)), Offset(x(p), y(p.value)), 2.5.dp.toPx())
            }
            drawCircle(c.labelTertiary, 1.5.dp.toPx(), Offset(x(p), y(p.cost)))
            drawCircle(c.accent, if (p == last) 4.dp.toPx() else 2.dp.toPx(), Offset(x(p), y(p.value)))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        InvestNote(first.day.format(format))
        InvestNote(last.day.format(format))
    }
    if (days + 1 > points.size) InvestNote(stringResource(R.string.iv_gap))
}
