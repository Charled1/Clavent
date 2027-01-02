package dev.clavent.opportunity.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.budget.ui.areaPath
import dev.clavent.budget.ui.dash
import dev.clavent.budget.ui.label
import dev.clavent.budget.ui.linePath
import dev.clavent.opportunity.Trial
import dev.clavent.opportunity.TrialEnd
import dev.clavent.opportunity.TrialRules
import dev.clavent.opportunity.TrialState
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpColors
import dev.clavent.ui.theme.Space
import java.time.LocalDate
import java.time.temporal.ChronoUnit

private const val THIN = 1.4f
private const val THICK = 3f
private const val HATCH = 6f
private const val HEADROOM = 1.15f

/** A dive: the thin upper edge is the money, the thick lower one counts the user's hours too; the hatching between is their work. */
private fun DrawScope.dive(
    t: Trial,
    until: LocalDate,
    color: Color,
    amber: Color,
    base: Color,
    x: (Float) -> Float,
    y: (Long) -> Float,
) {
    val days = ChronoUnit.DAYS.between(t.startedOn, until).coerceAtLeast(0).toInt()

    fun edge(of: (LocalDate) -> Long) = listOf(Offset(x(0f), y(0))) + (0..days).map { d -> Offset(x(d + 1f), y(of(t.startedOn.plusDays(d.toLong())))) }
    val upper = edge { t.pocket(it) }
    val lower = edge { t.real(it) }
    clipPath(areaPath(upper, lower)) {
        val step = HATCH.dp.toPx()
        var at = upper.first().x - size.height
        while (at < upper.last().x) {
            drawLine(color.copy(alpha = 0.6f), Offset(at, size.height), Offset(at + size.height, 0f), 2.dp.toPx())
            at += step * 1.4f
        }
    }
    drawPath(linePath(upper), color, style = Stroke(THIN.dp.toPx()))
    drawPath(linePath(lower), color, style = Stroke(THICK.dp.toPx(), cap = StrokeCap.Round))
    val end = lower.last()
    if (t.end == TrialEnd.MONEY || t.end == TrialEnd.HOURS || t.state == TrialState.FAILED) {
        drawLine(amber, end - Offset(7.dp.toPx(), 0f), end + Offset(7.dp.toPx(), 0f), 4.dp.toPx(), StrokeCap.Round)
    } else {
        drawCircle(base, 5.dp.toPx(), end)
        drawCircle(color, 5.dp.toPx(), end, style = Stroke(3.dp.toPx()))
    }
}

private fun shade(
    t: Trial,
    c: CpColors,
): Color =
    when (t.state) {
        TrialState.RUNNING -> c.accent
        TrialState.PASSED -> c.success
        else -> c.labelSecondary
    }

/** Both sides of a running trial on the same days: who came above the surface, what it cost below it. */
@Composable
internal fun TrialChart(
    t: Trial,
    today: LocalDate,
) {
    val c = Cp.colors
    val look = MoneyLook(false, res().configuration.locales[0])
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium
    val need = t.plan.needed(t.views)
    val pace = TrialRules.pace(t, today)
    val spoken = stringResource(R.string.opp_trial_spoken, t.came, need, look.lira(-t.real()), look.lira(t.plan.floor), look.day(t.lastDay))
    val goal = stringResource(R.string.opp_trial_goal, need)
    val floor = stringResource(R.string.opp_trial_floor, look.lira(t.plan.floor))
    val people = stringResource(R.string.opp_trial_people)
    val cost = stringResource(R.string.opp_trial_cost)
    val now = stringResource(R.string.opp_today)
    val going = pace?.let { stringResource(R.string.opp_trial_pace, it) }
    val line = with(LocalDensity.current) { small.lineHeight.toDp() }
    Canvas(Modifier.fillMaxWidth().padding(top = Space.lg).height(230.dp + line * 3).clearAndSetSemantics { contentDescription = spoken }) {
        val top = line.toPx() * 1.3f
        val surface = size.height * 0.52f
        val bed = size.height - line.toPx() * 2.5f
        val left = 5.dp.toPx()
        val right = size.width - 26.dp.toPx()
        val days = t.day(t.lastDay).toFloat()

        fun x(day: Float) = axis(day, days, right, left, clip = true)
        val high = maxOf(need, t.came, pace ?: 0) * HEADROOM

        fun up(n: Int) = surface - (surface - top) * n / high

        fun down(v: Long) = surface - v.toFloat() / t.plan.floor.coerceAtLeast(1) * (bed - surface)
        drawRect(c.bgLayer2, Offset(0f, surface), Size(size.width, bed - surface))
        gate(right, up(need), surface, bed, top, c)
        dive(t, minOf(today, t.lastDay), c.accent, c.warn, c.bgBase, ::x) { down(it).coerceAtMost(bed) }
        drawLine(c.labelPrimary, Offset(0f, surface), Offset(size.width, surface), 1.5.dp.toPx())
        val stairs = mutableListOf(Offset(x(0f), surface))
        for (n in t.counts) {
            val at = x(t.day(n.on).toFloat())
            stairs += Offset(at, stairs.last().y)
            stairs += Offset(at, up(n.came))
        }
        drawPath(linePath(stairs), c.accentText, style = Stroke(1.8.dp.toPx()))
        t.counts.forEach { drawCircle(c.accent, 5.dp.toPx(), Offset(x(t.day(it.on).toFloat()), up(it.came))) }
        val end = Offset(x(days), up(pace ?: 0))
        if (pace != null && t.running) {
            drawLine(c.accentText, stairs.last(), end, 2.dp.toPx(), StrokeCap.Round, dash(1f, 6f))
            drawCircle(c.bgBase, 5.dp.toPx(), end)
            drawCircle(c.accentText, 5.dp.toPx(), end, style = Stroke(2.dp.toPx()))
        }
        val here = x(t.day(today).toFloat())
        drawLine(c.labelPrimary, Offset(here, top), Offset(here, bed), 1.5.dp.toPx())
        val half = line.toPx() / 2
        clear(measurer, goal, small.copy(color = c.success), Offset(0f, up(need) - half - 3.dp.toPx()), c.bgBase)
        label(measurer, floor, small.copy(color = c.warn), Offset(0f, bed + half + 2.dp.toPx()))
        if (t.counts.isEmpty()) clear(measurer, people, small.copy(color = c.labelSecondary), Offset(0f, surface - half - 3.dp.toPx()), c.bgBase)
        clear(measurer, cost, small.copy(color = c.labelSecondary), Offset(0f, bed - half - 3.dp.toPx()), c.bgLayer2)
        // The sentence above says it too; in large letters it would sit on its own line.
        val room = right - x(t.day(today).toFloat())
        if (going != null && t.running && measurer.measure(going, small).size.width < room * ROOM) {
            label(
                measurer,
                going,
                small.copy(color = c.accentText),
                Offset(right - 9.dp.toPx(), (up(pace) + half + 14.dp.toPx()).coerceAtMost(surface - half)),
                1f,
            )
        }
        dates(measurer, look, t, now, here, small, c)
    }
}

/** Words that no line runs through. */
private fun DrawScope.clear(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    at: Offset,
    back: Color,
) {
    val box = measurer.measure(text, style).size
    drawRect(back, Offset(at.x, at.y - box.height / 2f + 1.dp.toPx()), Size(box.width + 3.dp.toPx(), box.height - 2.dp.toPx()))
    label(measurer, text, style, at)
}

/** The door of the last day: through the green part it goes on, below it ends. */
private fun DrawScope.gate(
    x: Float,
    need: Float,
    surface: Float,
    bed: Float,
    top: Float,
    c: CpColors,
) {
    val dots = dash(1f, 6f)
    drawLine(c.success, Offset(0f, need), Offset(x, need), 1.8.dp.toPx(), StrokeCap.Round, dots)
    drawLine(c.warn, Offset(0f, bed), Offset(x, bed), 1.8.dp.toPx(), StrokeCap.Round, dots)
    drawLine(c.success, Offset(x, top), Offset(x, need), 5.dp.toPx(), StrokeCap.Round)
    drawLine(c.warn, Offset(x, need + 7.dp.toPx()), Offset(x, surface), 5.dp.toPx(), StrokeCap.Round)
    drawLine(c.warn, Offset(x, surface), Offset(x, bed), 5.dp.toPx(), StrokeCap.Round)
}

private fun DrawScope.dates(
    measurer: TextMeasurer,
    look: MoneyLook,
    t: Trial,
    now: String,
    here: Float,
    small: TextStyle,
    c: CpColors,
) {
    val y = size.height
    val first = look.short(t.startedOn)
    val last = look.short(t.lastDay)
    val mine = measurer.measure(now, small).size.width / 2f
    val room = 8.dp.toPx()
    label(measurer, now, small.copy(color = c.labelPrimary), Offset(here, y), 0.5f)
    if (here - mine > measurer.measure(first, small).size.width + room) label(measurer, first, small.copy(color = c.labelTertiary), Offset(0f, y))
    if (here + mine < size.width - measurer.measure(last, small).size.width - room) label(measurer, last, small.copy(color = c.labelTertiary), Offset(size.width, y), 1f)
}

/** The last trials side by side, each going down from the same surface. */
@Composable
internal fun LedgerChart(
    trials: List<Trial>,
    today: LocalDate,
) {
    val c = Cp.colors
    val look = MoneyLook(false, res().configuration.locales[0])
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium
    val shown = trials.takeLast(SHOWN)
    val spoken = trials.map { stringResource(R.string.opp_ledger_spoken, it.plan.title, look.lira(it.pocket()), look.lira(it.real())) }.joinToString(". ")
    val above = stringResource(R.string.opp_ledger_above)
    val below = stringResource(R.string.opp_ledger_below)
    val floor = shown.maxOf { it.plan.floor }
    val bottom = stringResource(R.string.opp_ledger_floor, look.lira(floor))
    val line = with(LocalDensity.current) { small.lineHeight.toDp() }
    Canvas(Modifier.fillMaxWidth().padding(top = Space.lg).height(170.dp + line * 5).clearAndSetSemantics { contentDescription = spoken }) {
        val names = line.toPx() * 2 + 6.dp.toPx()
        val high = shown.maxOf { t -> t.lines.maxOfOrNull { t.pocket(it.on) } ?: 0L }.coerceAtLeast(0)
        val low = maxOf(floor, shown.maxOf { t -> -(t.lines.minOfOrNull { t.real(it.on) } ?: 0L) }).coerceAtLeast(1)
        val top = line.toPx() + 4.dp.toPx()
        val bed = size.height - line.toPx() * 1.4f
        val perKurus = (bed - top - names) / (high + low)
        val surface = top + names + high * perKurus

        fun y(v: Long) = surface - v * perKurus
        drawRect(c.bgLayer2, Offset(0f, surface), Size(size.width, bed - surface))
        drawLine(c.warn, Offset(0f, y(-floor)), Offset(size.width, y(-floor)), 1.8.dp.toPx(), StrokeCap.Round, dash(1f, 6f))
        val spans = shown.map { ChronoUnit.DAYS.between(it.startedOn, if (it.running) it.lastDay else it.endedOn ?: it.lastDay).toInt().coerceAtLeast(SHORTEST) + 1 }
        val gap = 14.dp.toPx()
        // One short trial alone would be stretched into a lie about its length.
        val perDay = (size.width - 10.dp.toPx() - gap * (shown.size - 1)) / maxOf(spans.sum(), if (shown.size == 1) ALONE else LEAST)
        var from = 2.dp.toPx()
        shown.forEachIndexed { i, t ->
            val at = from
            val wide = spans[i] * perDay
            dive(t, if (t.running) minOf(today, t.lastDay) else t.endedOn ?: t.lastDay, shade(t, c), c.warn, c.bgBase, { at + it * perDay }, ::y)
            // The page of one trial carries its name already.
            if (shown.size > 1) {
                val style = small.copy(color = c.labelPrimary)
                val fits = t.plan.title.split(' ').all { measurer.measure(it, style).size.width <= wide }
                val name = measurer.measure(t.plan.title, style, TextOverflow.Ellipsis, maxLines = if (fits) 2 else 1, constraints = Constraints(maxWidth = wide.toInt().coerceAtLeast(1)))
                val peak = (t.lines.maxOfOrNull { t.pocket(it.on) } ?: 0L).coerceAtLeast(0)
                drawText(name, topLeft = Offset(at, y(peak) - name.size.height - 5.dp.toPx()))
            }
            from += wide + gap
        }
        drawLine(c.labelPrimary, Offset(0f, surface), Offset(size.width, surface), 1.5.dp.toPx())
        val half = line.toPx() / 2
        label(measurer, above, small.copy(color = c.labelTertiary), Offset(0f, half))
        label(measurer, bottom, small.copy(color = c.warn), Offset(0f, size.height))
        label(measurer, below, small.copy(color = c.labelTertiary), Offset(size.width, bed - half - 2.dp.toPx()), 1f)
    }
}

private const val ROOM = 0.7f
private const val SHOWN = 4
private const val SHORTEST = 9
private const val LEAST = 28
private const val ALONE = 15

/** How many saw it, of the number that lets anything be said. */
@Composable
internal fun SeenBar(t: Trial) {
    val c = Cp.colors
    val share = (t.views.toFloat() / t.plan.views).coerceIn(0f, 1f)
    Canvas(Modifier.fillMaxWidth().padding(top = Space.xs).height(10.dp)) {
        val y = size.height / 2
        val pad = 2.dp.toPx()
        drawLine(c.borderStrong, Offset(pad, y), Offset(size.width - pad, y), 4.dp.toPx(), StrokeCap.Round)
        if (share > 0) drawLine(c.labelPrimary, Offset(pad, y), Offset(pad + (size.width - 2 * pad) * share, y), 4.dp.toPx(), StrokeCap.Round)
    }
}
