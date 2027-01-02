package dev.clavent.goals.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.FAN
import dev.clavent.budget.ui.MoneyScale
import dev.clavent.budget.ui.areaPath
import dev.clavent.budget.ui.dash
import dev.clavent.budget.ui.label
import dev.clavent.budget.ui.linePath
import dev.clavent.budget.ui.lineStroke
import dev.clavent.goals.DayMark
import dev.clavent.goals.Goal
import dev.clavent.goals.MeterKind
import dev.clavent.goals.Reading
import dev.clavent.goals.Step
import dev.clavent.goals.Who
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpColors
import dev.clavent.ui.theme.Space
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** One calendar for everything on it: records end at today, forecasts begin there. */
internal class Span(
    val from: LocalDate,
    val today: LocalDate,
    val to: LocalDate,
) {
    private val length = ChronoUnit.DAYS.between(from, to).coerceAtLeast(1)

    fun at(d: LocalDate): Float = axis(ChronoUnit.DAYS.between(from, d), length, 1f, clip = true)

    companion object {
        private const val BACK = 84L
        private const val FORTH = 200L
        private const val LEAST = 28L

        /** Wide enough for every goal, but the past never squeezes the coming weeks away. */
        fun of(
            goals: List<Goal>,
            readings: Map<String, Reading>,
            today: LocalDate,
        ): Span {
            val starts = goals.mapNotNull { g -> readings[g.id]?.past?.firstOrNull()?.day ?: g.startedOn }
            val ends = goals.mapNotNull { g -> g.due ?: readings[g.id]?.until }
            val from = (starts.minOrNull() ?: today).coerceIn(today.minusDays(BACK), today.minusDays(LEAST))
            val to = (ends.maxOrNull() ?: today).coerceIn(today.plusDays(LEAST), today.plusDays(FORTH))
            return Span(from, today, to)
        }
    }
}

private fun List<Offset>.stairs(): List<Offset> = zipWithNext().flatMap { (a, b) -> listOf(a, Offset(b.x, a.y)) } + takeLast(1)

/** Records as a solid line, the coming days as a band with a dotted middle, the target as a thin dotted level. */
private fun DrawScope.amounts(
    r: Reading,
    span: Span,
    c: CpColors,
    top: Float,
    bottom: Float,
    left: Float = 0f,
    right: Float = size.width,
) {
    val value = r.value ?: return
    val target = r.target ?: return
    val past = r.past.filter { it.day >= span.from }
    val ahead = r.ahead.filter { it.date <= span.to }

    fun x(d: LocalDate) = axis(span.at(d), 1, right, left)
    val scale = MoneyScale(past.map { it.value } + ahead.map { it.high } + ahead.map { it.low } + value + target, top, bottom)
    drawLine(c.labelTertiary, Offset(left, scale.y(target)), Offset(right, scale.y(target)), 1.dp.toPx(), pathEffect = dash(2f, 4f))
    val origin = Offset(x(span.today), scale.y(value))
    if (ahead.isNotEmpty()) {
        val high = listOf(origin) + ahead.map { Offset(x(it.date), scale.y(it.high)) }
        val low = listOf(origin) + ahead.map { Offset(x(it.date), scale.y(it.low)) }
        drawPath(areaPath(high, low), c.accent, alpha = FAN)
        drawPath(linePath(listOf(origin) + ahead.map { Offset(x(it.date), scale.y(it.mid)) }), c.accentText, style = lineStroke(dash(1f, 6f)))
    }
    drawPath(linePath(past.map { Offset(x(it.day), scale.y(it.value)) }.stairs()), c.accentText, style = lineStroke())
}

private fun DrawScope.today(
    span: Span,
    c: CpColors,
    left: Float = 0f,
    right: Float = size.width,
) {
    val x = left + (right - left) * span.at(span.today)
    drawLine(c.labelPrimary, Offset(x, 0f), Offset(x, size.height), 1.5.dp.toPx())
}

/** Weeks as bars: how many of the days were met, against how many should be. A week without any record is only its outline. */
private fun DrawScope.weeks(
    r: Reading,
    span: Span,
    c: CpColors,
    top: Float,
    bottom: Float,
) {
    val need = r.target ?: return
    val high = bottom - top
    drawLine(c.labelTertiary, Offset(0f, top), Offset(size.width, top), 1.dp.toPx(), pathEffect = dash(2f, 4f))
    for (week in r.weeks.filter { it.last().day >= span.from }) {
        val a = span.at(week.first().day) * size.width + 1.5.dp.toPx()
        val b = span.at(week.last().day) * size.width
        val wide = (b - a).coerceAtLeast(3.dp.toPx())
        val part = (week.count { it.met == true } / need).toFloat().coerceAtMost(1f)
        if (part > 0) drawRect(c.accentText, Offset(a, bottom - high * part), Size(wide, high * part))
        drawLine(c.borderStrong, Offset(a, bottom), Offset(a + wide, bottom), 2.dp.toPx())
    }
}

/** Steps on their days: done ones filled, coming ones open; who does it is written on the page, not here. */
private fun DrawScope.stops(
    steps: List<Step>,
    planned: List<LocalDate>,
    span: Span,
    c: CpColors,
    y: Float,
    left: Float = 0f,
    right: Float = size.width,
    due: LocalDate? = null,
) {
    fun x(d: LocalDate) = axis(span.at(d), 1, right, left)
    val now = x(span.today)
    val r = 5.dp.toPx()
    drawLine(c.accentText, Offset(left, y), Offset(now, y), 2.dp.toPx(), StrokeCap.Round)
    drawLine(c.accentText, Offset(now, y), Offset(right, y), 2.dp.toPx(), StrokeCap.Round, dash(1f, 6f))
    for (s in steps.filter { it.every == null }) {
        val at = Offset(x(s.doneOn ?: s.day ?: continue).coerceIn(left + r, right - r), y)
        drawCircle(c.bgBase, r + 2.dp.toPx(), at)
        if (s.done) drawCircle(c.success, r, at) else drawCircle(if (s.overdue(span.today)) c.warn else c.accentText, r, at, style = Stroke(2.dp.toPx()))
    }
    for (d in planned.filter { it <= span.to }) drawCircle(c.accentText, r, Offset(x(d).coerceIn(left + r, right - r), y), style = Stroke(2.dp.toPx()))
    due?.takeIf { it in span.today..span.to }?.let {
        val at = x(it).coerceAtMost(right - 1.dp.toPx())
        drawLine(c.labelPrimary, Offset(at, y - 8.dp.toPx()), Offset(at, y + 8.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
    }
}

/** One goal's strip on the shared calendar. */
@Composable
internal fun GoalStrip(
    goal: Goal,
    reading: Reading?,
    span: Span,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    Canvas(modifier.fillMaxWidth().height(44.dp).clearAndSetSemantics {}) {
        val top = 6.dp.toPx()
        val bottom = size.height - 6.dp.toPx()
        when {
            reading == null -> Unit
            reading.days.isNotEmpty() -> weeks(reading, span, c, top, bottom)
            reading.value != null && reading.past.isNotEmpty() -> amounts(reading, span, c, top, bottom)
            else -> stops(goal.plan.steps, reading.planned, span, c, size.height / 2, due = goal.due)
        }
    }
}

/** Under the goals: where the calendar begins, today, and where it ends. Empty without goals: only today is known. */
@Composable
internal fun SpanAxis(
    span: Span,
    from: String,
    to: String,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val now = MaterialTheme.typography.labelMedium.copy(color = c.labelPrimary)
    val word = stringResource(R.string.money_today)
    Canvas(Modifier.fillMaxWidth().height(24.dp).clearAndSetSemantics {}) { axis(measurer, span, from, to, word, small, now, size.height / 2) }
}

private fun DrawScope.axis(
    measurer: TextMeasurer,
    span: Span,
    from: String,
    to: String,
    word: String,
    small: TextStyle,
    now: TextStyle,
    y: Float,
) {
    val at = span.at(span.today)
    val gap = 8.dp.toPx()
    val half = measurer.measure(word, now).size.width / 2f
    val x = (size.width * at).coerceIn(half, size.width - half)
    if (measurer.measure(from, small).size.width + gap < x - half) label(measurer, from, small, Offset(0f, y))
    if (size.width - measurer.measure(to, small).size.width - gap > x + half) label(measurer, to, small, Offset(size.width, y), 1f)
    label(measurer, word, now, Offset(x, y), 0.5f)
}

/** An empty calendar: today, and nothing on it yet. */
@Composable
internal fun EmptyLine() {
    val c = Cp.colors
    val today = LocalDate.now()
    val span = Span(today.minusDays(30), today, today.plusDays(60))
    Column(Modifier.fillMaxWidth().padding(top = Space.xl)) {
        Canvas(Modifier.fillMaxWidth().height(72.dp).clearAndSetSemantics {}) {
            val y = size.height / 2
            drawLine(c.borderStrong, Offset(0f, y), Offset(size.width, y), 2.dp.toPx(), StrokeCap.Round, dash(1f, 7f))
            today(span, c)
        }
        SpanAxis(span, "", "")
    }
}

/** The goal's own chart: records, today, what is likely, the target, and a green mark on each day the agent worked. */
@Composable
internal fun GoalChart(
    goal: Goal,
    reading: Reading,
    words: GoalWords,
    worked: List<LocalDate>,
    today: LocalDate,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val strong = MaterialTheme.typography.labelLarge.copy(color = c.labelPrimary)
    val now = MaterialTheme.typography.labelMedium.copy(color = c.labelPrimary)
    val word = stringResource(R.string.money_today)
    val band = stringResource(R.string.goals_chart_band)
    val money = goal.meter.kind != MeterKind.PHONE_LEFT
    val say: (Double) -> String = { if (money) words.look.lira(it.toLong()) else words.number(it) }
    val span = Span.of(listOf(goal), mapOf(goal.id to reading), today)
    val spoken = words.headline(goal, reading) + ". " + words.sentence(goal, reading)
    val flat = reading.past.isEmpty()
    Column(Modifier.fillMaxWidth().padding(top = Space.md)) {
        Canvas(Modifier.fillMaxWidth().height(if (flat) 96.dp else 212.dp).clearAndSetSemantics { contentDescription = spoken }) {
            val floor = size.height - 40.dp.toPx()
            val top = 26.dp.toPx()
            val x = size.width * span.at(today)
            drawLine(c.labelPrimary, Offset(x, 0f), Offset(x, floor + 14.dp.toPx()), 1.5.dp.toPx())
            if (flat) {
                stops(goal.plan.steps, reading.planned, span, c, floor / 2, due = goal.due)
            } else {
                amounts(reading, span, c, top, floor)
                val scale = MoneyScale(reading.past.map { it.value } + reading.ahead.flatMap { listOf(it.high, it.low) } + (reading.value ?: 0.0) + (reading.target ?: 0.0), top, floor)
                reading.target?.let { label(measurer, say(it), small, Offset(0f, scale.y(it) - 9.dp.toPx())) }
                reading.value?.let { v ->
                    val at = Offset(x, scale.y(v))
                    drawCircle(c.bgBase, 7.dp.toPx(), at)
                    drawCircle(c.labelPrimary, 5.dp.toPx(), at)
                    val text = measurer.measure(say(v), strong).size
                    val end = at - Offset(8.dp.toPx(), 14.dp.toPx())
                    // The record's own line runs behind the number.
                    drawRect(c.bgBase, end - Offset(text.width + 3.dp.toPx(), text.height / 2f), Size(text.width + 6.dp.toPx(), text.height.toFloat()), alpha = 0.85f)
                    label(measurer, say(v), strong, end, 1f)
                }
                if (reading.ahead.isNotEmpty() && size.width - x > 120.dp.toPx()) label(measurer, band, small, Offset(size.width, 11.dp.toPx()), 1f)
            }
            for (d in worked.filter { it >= span.from }) {
                val at = size.width * span.at(d)
                drawLine(c.success, Offset(at, floor + 4.dp.toPx()), Offset(at, floor + 13.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
            }
            axis(measurer, span, words.look.short(span.from), words.look.short(span.to), word, small, now, size.height - 9.dp.toPx())
        }
    }
}

/** Every day since the start, a week to a row: filled when met, empty when not, a short dash when nothing was written. */
@Composable
internal fun DayGrid(
    days: List<DayMark>,
    spoken: String,
    modifier: Modifier = Modifier,
) {
    val c = Cp.colors
    val rows = days.chunked(7).takeLast(ROWS)
    Canvas(modifier.fillMaxWidth().height((rows.size * 34).dp).clearAndSetSemantics { contentDescription = spoken }) {
        val gap = 6.dp.toPx()
        val wide = (size.width - 6 * gap) / 7
        val tall = 28.dp.toPx()
        val round = CornerRadius(6.dp.toPx())
        rows.forEachIndexed { row, week ->
            week.forEachIndexed { i, d ->
                val at = Offset(i * (wide + gap), row * 34.dp.toPx())
                when (d.met) {
                    true -> drawRoundRect(c.success, at, Size(wide, tall), round)
                    false -> drawRoundRect(c.labelTertiary, at, Size(wide, tall), round, Stroke(1.5.dp.toPx()))
                    null -> {
                        val mid = at + Offset(wide / 2, tall / 2)
                        drawLine(c.labelTertiary, mid - Offset(6.dp.toPx(), 0f), mid + Offset(6.dp.toPx(), 0f), 2.dp.toPx(), StrokeCap.Round)
                    }
                }
            }
        }
    }
}

private const val ROWS = 8

/** The line of a plan that has not begun: everything on it is ahead of today. */
@Composable
internal fun PlanLine(
    steps: List<Step>,
    due: LocalDate?,
    today: LocalDate,
    words: GoalWords,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val name = MaterialTheme.typography.labelMedium.copy(color = c.labelPrimary)
    val me = stringResource(R.string.goals_who_agent)
    val you = stringResource(R.string.goals_who_user)
    val last = stringResource(R.string.goals_last_day)
    val dated = steps.filter { it.day != null && it.every == null }.sortedBy { it.day }
    val end = listOfNotNull(due, dated.lastOrNull()?.day).maxOrNull() ?: return
    val grown = LocalDensity.current.fontScale.coerceAtLeast(1f)
    val spoken = dated.joinToString { "${words.look.day(it.day!!)} ${it.text}" }
    Canvas(Modifier.fillMaxWidth().padding(vertical = Space.md).height(92.dp * grown).clearAndSetSemantics { contentDescription = spoken }) {
        val span = Span(today, today, end)
        val pad = 8.dp.toPx()
        val y = size.height / 2
        val far = 34.dp.toPx() * grown
        val between = 14.dp.toPx() * grown

        fun x(d: LocalDate) = axis(span.at(d), 1, size.width - pad, pad)
        drawLine(c.accentText, Offset(pad, y), Offset(size.width - pad, y), 2.5.dp.toPx(), StrokeCap.Round, dash(1f, 7f))
        drawLine(c.labelPrimary, Offset(pad, y - 14.dp.toPx()), Offset(pad, y + 14.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        // Neighbours take turns above and below, so their names do not run into each other.
        var above = -Float.MAX_VALUE
        var below = -Float.MAX_VALUE

        fun name(
            at: Float,
            text: String,
            under: String,
        ) {
            val wide = maxOf(measurer.measure(text, name).size.width, measurer.measure(under, small).size.width).toFloat()
            val start = (at - wide / 2).coerceIn(0f, (size.width - wide).coerceAtLeast(0f))
            val up = start >= above + pad
            if (!up && start < below + pad) return
            val lift = if (up) -1 else 1
            label(measurer, text, name, Offset(at, y + lift * far - if (up) 0f else between), 0.5f)
            label(measurer, under, small, Offset(at, y + lift * far + if (up) between else 0f), 0.5f)
            if (up) above = start + wide else below = start + wide
        }
        for (s in dated) {
            val at = Offset(x(s.day!!), y)
            drawCircle(c.bgBase, 8.dp.toPx(), at)
            drawCircle(if (s.who == Who.AGENT) c.accentText else c.success, 5.dp.toPx(), at)
        }
        due?.let { drawLine(c.labelPrimary, Offset(x(it), y - 9.dp.toPx()), Offset(x(it), y + 9.dp.toPx()), 2.dp.toPx(), StrokeCap.Round) }
        for (s in dated) name(x(s.day!!), words.look.short(s.day!!), if (s.who == Who.AGENT) me else you)
        due?.takeIf { d -> dated.none { it.day == d } }?.let { name(x(it), words.look.short(it), last) }
    }
}
