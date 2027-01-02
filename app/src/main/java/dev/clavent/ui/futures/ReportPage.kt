package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.budget.ui.label
import dev.clavent.futures.DailyReport
import dev.clavent.futures.DayStory
import dev.clavent.futures.DayTrade
import dev.clavent.futures.HypothesisState
import dev.clavent.futures.Kind
import dev.clavent.futures.OffPlan
import dev.clavent.futures.Position
import dev.clavent.futures.TradingDay
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import kotlin.math.abs

/** Rapor: seven days, what costs took of one of them, and whether a result came from the plan or from luck. */
@Composable
internal fun ReportPage(
    page: DailyReportPage?,
    positions: List<Position>,
    now: Long,
    onFull: () -> Unit,
    onAsk: (day: String) -> Unit,
) {
    val cash = rememberCash()
    if (page == null) {
        MoneyHeadline(stringResource(R.string.vd_report_reading))
        return
    }
    val locale = LocalConfiguration.current.locales[0]
    val today = TradingDay.dayOf(now)
    val reports = remember(page) { (listOfNotNull(page.today) + page.finished).associateBy { it.date } }
    val days = remember(today) { (6 downTo 0).map { today.minusDays(it.toLong()) } }
    val stories = remember(page, positions, days) { days.associateWith { d -> reports[d]?.let { DayStory.of(it, positions) } } }
    // Real days and virtual ones are different money; the week shows the real ones as soon as there is one.
    val kind = if (stories.values.any { it?.kind == Kind.REAL }) Kind.REAL else Kind.PAPER
    var picked by rememberSaveable { mutableStateOf<String?>(null) }
    val day = days.firstOrNull { it.toString() == picked } ?: days.lastOrNull { stories[it] != null } ?: today
    val story = stories[day]
    val report = reports[day]
    val name = day.format(DateTimeFormatter.ofPattern("d MMMM", locale))
    val net = story?.money?.net
    MoneyHeadline(
        when {
            net == null -> stringResource(if (day == today) R.string.vd_day_none_today else R.string.vd_day_none, name)
            net >= 0 -> if (day == today) stringResource(R.string.vd_day_won_today, cash.usd(net)) else stringResource(R.string.vd_day_won, name, cash.usd(net))
            else -> if (day == today) stringResource(R.string.vd_day_lost_today, cash.usd(-net)) else stringResource(R.string.vd_day_lost, name, cash.usd(-net))
        },
    )
    val week = stories.values.filter { it?.kind == kind }.sumOf { it?.money?.net ?: 0.0 }
    val off = story?.trades?.count { it.off != null } ?: 0
    MoneyText(
        listOfNotNull(
            stringResource(R.string.vd_day_virtual).takeIf { story != null && story.kind != Kind.REAL },
            when {
                story == null -> stringResource(R.string.vd_day_none_text)
                off > 0 -> pluralStringResource(R.plurals.vd_day_off, off, off)
                (net ?: 0.0) < 0 -> stringResource(R.string.vd_day_planned_loss)
                else -> stringResource(R.string.vd_day_planned)
            },
            stringResource(if (kind == Kind.REAL) R.string.vd_week else R.string.vd_week_virtual, cash.signed(week)),
        ).joinToString(" "),
    )
    Week(days, stories.mapValues { (_, s) -> s?.takeIf { it.kind == kind }?.money?.net }, day, cash) { picked = it.toString() }
    if (story != null) {
        Costs(story, cash)
        Plan(story, cash)
    }
    if (report != null) Rest(report, cash, onFull) { onAsk(report.day) }
}

@Composable
private fun Week(
    days: List<LocalDate>,
    nets: Map<LocalDate, Double?>,
    chosen: LocalDate,
    cash: Cash,
    onPick: (LocalDate) -> Unit,
) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelSmall.copy(color = c.labelSecondary)
    val pick by rememberUpdatedState(onPick)
    Canvas(
        Modifier.fillMaxWidth().padding(top = Space.lg).height(92.dp).clearAndSetSemantics {}
            .pointerInput(days) { detectTapGestures { at -> pick(days[(at.x / size.width * days.size).toInt().coerceIn(0, days.lastIndex)]) } },
    ) {
        val middle = size.height / 2
        val most = nets.values.mapNotNull { it?.let(::abs) }.maxOrNull()?.coerceAtLeast(1.0) ?: 1.0
        drawLine(c.borderStrong, Offset(0f, middle), Offset(size.width, middle), 1.dp.toPx())
        days.forEachIndexed { i, d ->
            val x = axis(i + 0.5f, days.size, size.width)
            val v = nets[d]
            if (v == null) {
                drawCircle(c.labelTertiary, 3.dp.toPx(), Offset(x, middle))
                return@forEachIndexed
            }
            val tall = axis(abs(v), most, 26.dp.toPx()).coerceAtLeast(2.dp.toPx())
            val wide = 26.dp.toPx()
            drawPath(bar(x - wide / 2, if (v >= 0) middle - tall else middle, wide, tall), if (v >= 0) c.success else c.warn, alpha = if (d == chosen) 1f else 0.6f)
            val gone = tall + 9.dp.toPx()
            label(measurer, cash.signed(v).dropLast(2), small, Offset(x, if (v >= 0) middle - gone else middle + gone), 0.5f)
        }
    }
    Row(Modifier.fillMaxWidth()) {
        days.forEach { d ->
            val on = d == chosen
            val full = d.format(DateTimeFormatter.ofPattern("d MMMM", locale)) + ", " + (nets[d]?.let { cash.signed(it) } ?: stringResource(R.string.vd_day_no_trade))
            Text(
                d.format(DateTimeFormatter.ofPattern("EEE", locale)),
                Modifier.weight(1f).clip(Radius.sm).selectable(on, role = Role.Tab) { onPick(d) }.heightIn(min = Space.touch).padding(top = Space.md)
                    .clearAndSetSemantics { contentDescription = full },
                style = MaterialTheme.typography.labelLarge,
                color = if (on) c.accentText else c.labelTertiary,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

/** From what the trades moved down to what was left. */
@Composable
private fun Costs(
    story: DayStory,
    cash: Cash,
) {
    val c = Cp.colors
    val m = story.money
    val measurer = rememberTextMeasurer()
    val plain = MaterialTheme.typography.labelLarge.copy(color = c.labelSecondary)
    val strong = MaterialTheme.typography.labelLarge.copy(color = c.labelPrimary)
    val rows =
        listOfNotNull(
            Triple(stringResource(R.string.vd_cost_trades), m.moved, true),
            m.commission?.let { Triple(stringResource(if (m.withSlippage) R.string.vd_cost_both else R.string.vd_cost_commission), it, false) },
            m.funding?.let { Triple(stringResource(R.string.vd_cost_funding), it, false) },
        )
    val left = stringResource(R.string.vd_cost_left)
    val text =
        when {
            m.costs == 0.0 -> stringResource(R.string.vd_costs_unknown)
            m.moved > 0 -> stringResource(R.string.vd_costs_share, cash.usd(-m.costs / m.moved * 10))
            else -> stringResource(R.string.vd_costs_added, cash.usd(-m.costs))
        }
    MoneySection(stringResource(R.string.vd_costs), text) {
        val spoken = rows.joinToString { it.first + " " + cash.signed(it.second, 2) } + ", " + left + " " + cash.signed(m.net, 2)
        Canvas(Modifier.fillMaxWidth().padding(top = Space.sm).height((32 * (rows.size + 1)).dp).clearAndSetSemantics { contentDescription = spoken }) {
            val sums = rows.runningFold(0.0) { a, r -> a + r.second }
            val low = sums.min()
            val span = (sums.max() - low).coerceAtLeast(0.01)
            val from = size.width * 0.36f
            val wide = size.width * 0.38f

            fun x(v: Double) = axis(v, span, from + wide, from, low)
            drawLine(c.borderStrong, Offset(x(0.0), 0f), Offset(x(0.0), size.height), 1.dp.toPx())
            (rows + Triple(left, m.net, true)).forEachIndexed { i, (name, v, whole) ->
                val y = (32 * i + 6).dp.toPx()
                val a = if (i == rows.size) 0.0 else sums[i]
                val shape = bar(minOf(x(a), x(a + v)), y, abs(x(a + v) - x(a)).coerceAtLeast(2.dp.toPx()), 20.dp.toPx(), 3.dp.toPx())
                if (v >= 0) {
                    drawPath(shape, c.success)
                } else if (whole) {
                    drawPath(shape, c.warn)
                } else {
                    hatch(shape, c.warn)
                }
                label(measurer, name, if (whole) strong else plain, Offset(0f, y + 10.dp.toPx()))
                label(measurer, cash.signed(v, 2), strong, Offset(size.width, y + 10.dp.toPx()), 1f)
            }
        }
        if (story.kind == Kind.REAL) MoneyNote(stringResource(R.string.vd_costs_slippage))
    }
}

/** A gain without the plan is luck; a loss with it is not a mistake. */
@Composable
private fun Plan(
    story: DayStory,
    cash: Cash,
) {
    if (story.trades.isEmpty()) return
    var picked by rememberSaveable(story.trades.first().position.id) { mutableStateOf(story.trades.first().position.id) }
    val cells =
        listOf(
            R.string.vd_quad_plan_won to story.trades.filter { it.off == null && it.net >= 0 },
            R.string.vd_quad_plan_lost to story.trades.filter { it.off == null && it.net < 0 },
            R.string.vd_quad_off_won to story.trades.filter { it.off != null && it.net >= 0 },
            R.string.vd_quad_off_lost to story.trades.filter { it.off != null && it.net < 0 },
        )
    MoneySection(stringResource(R.string.vd_quad), stringResource(R.string.vd_quad_text)) {
        cells.chunked(2).forEach { pair ->
            Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                pair.forEach { (name, trades) -> Quarter(stringResource(name), trades, picked, cash, Modifier.weight(1f)) { picked = it } }
            }
        }
        val chosen = story.trades.firstOrNull { it.position.id == picked } ?: story.trades.first()
        MoneyText(coinName(chosen.position.symbol) + ": " + tradeWords(chosen), Modifier.padding(top = Space.sm))
    }
}

@Composable
private fun tradeWords(t: DayTrade): String =
    when (t.off) {
        null -> exitWords(t.position).replaceFirstChar { it.uppercase() } + ". " + stringResource(if (t.net < 0) R.string.vd_word_loss else R.string.vd_word_gain)
        OffPlan.BY_HAND -> stringResource(R.string.vd_word_hand)
        OffPlan.FORCED -> stringResource(R.string.vd_word_forced)
        OffPlan.LOST_MORE -> stringResource(R.string.vd_word_more)
        OffPlan.STEP_REFUSED -> stringResource(R.string.vd_word_refused)
    }

@Composable
private fun Quarter(
    name: String,
    trades: List<DayTrade>,
    picked: String,
    cash: Cash,
    modifier: Modifier,
    onPick: (String) -> Unit,
) {
    val c = Cp.colors
    Column(modifier) {
        Text(name, style = MaterialTheme.typography.bodySmall, color = c.labelTertiary)
        if (trades.isEmpty()) Text(stringResource(R.string.vd_none), Modifier.padding(vertical = Space.md), style = MaterialTheme.typography.bodyMedium, color = c.labelTertiary)
        trades.forEach { t ->
            val on = t.position.id == picked
            Row(
                Modifier.fillMaxWidth().clip(Radius.sm).selectable(on, role = Role.RadioButton) { onPick(t.position.id) }.heightIn(min = Space.touch),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    coinName(t.position.symbol) + " " + cash.signed(t.net),
                    style = MaterialTheme.typography.titleSmall,
                    color = if (on) c.accentText else c.labelPrimary,
                )
            }
        }
    }
}

/** The day's question, what was let go, and the way to everything counted. */
@Composable
private fun Rest(
    report: DailyReport,
    cash: Cash,
    onFull: () -> Unit,
    onAsk: () -> Unit,
) {
    report.missed?.total?.let { m ->
        MoneySection(stringResource(R.string.vd_missed)) {
            MoneyLine(
                pluralStringResource(R.plurals.vd_missed_title, m.trades, m.trades),
                stringResource(R.string.vd_missed_text, m.missedWins, m.avoidedLosses),
                cash.ten(m.avgR),
                last = true,
            )
        }
    }
    MoneySection(stringResource(R.string.vd_question), stringResource(R.string.vd_question_text)) {
        report.check?.let { CheckCard(it, report.demo, 0.dp) }
        // An open check already shows the claim it waits for.
        if (report.check?.state != HypothesisState.OPEN) ClaimCard(report.hypothesis, report.demo, 0.dp)
    }
    MoneyGo(stringResource(R.string.vd_report_full), Modifier.padding(top = Space.lg)) { onFull() }
    MoneyGo(stringResource(R.string.daily_ask), Modifier) { onAsk() }
}
