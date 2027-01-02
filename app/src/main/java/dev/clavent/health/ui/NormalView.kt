package dev.clavent.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.health.HealthMetric
import dev.clavent.signal.Deviations
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpColors
import dev.clavent.ui.theme.Space
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

private const val BAND = 0.16f
private const val IN_BAND = 0.8f

internal fun ownName(m: HealthMetric): Int =
    when (m) {
        HealthMetric.SLEEP -> R.string.health_own_sleep
        HealthMetric.PULSE -> R.string.health_own_pulse
        HealthMetric.SPO2 -> R.string.health_own_spo2
        HealthMetric.STEPS -> R.string.health_own_steps
        HealthMetric.WEIGHT -> R.string.health_own_weight
        else -> R.string.health_own_pressure
    }

private fun saying(spot: Spot): Int =
    when (spot) {
        Spot.HIGH -> R.string.health_spot_high
        Spot.HIGH_END -> R.string.health_spot_high_end
        Spot.INSIDE -> R.string.health_spot_inside
        Spot.LOW_END -> R.string.health_spot_low_end
        Spot.LOW -> R.string.health_spot_low
    }

/** The Today tab's first sentence and its mound; nothing before the first record. */
@Composable
internal fun OwnNormal(all: Map<HealthMetric, Normal>) {
    val lead = leadingNormal(all) ?: return
    if (lead.usual == null) {
        MoneyHeadline(fewSentence(lead))
        FewDays(lead)
        return
    }
    val spot = lead.spot
    val first =
        if (spot == null) stringResource(R.string.health_nothing_today) else stringResource(saying(spot), stringResource(ownName(lead.metric)))
    val other = Normal.METRICS.mapNotNull { all[it] }.firstOrNull { it.metric != lead.metric && it.outside }
    val second = other?.spot?.let { " " + stringResource(saying(it), stringResource(ownName(other.metric))) }.orEmpty()
    MoneyHeadline(first + second)
    MoundView(lead)
    MoneyNote(moundNote(lead))
}

@Composable
internal fun fewSentence(n: Normal): String {
    val have = n.days.size + if (n.today != null) 1 else 0
    return pluralStringResource(R.plurals.health_few, have, have, Deviations.MIN_DAYS)
}

/** What a dot is, and that a range out of few days is a rough one. */
@Composable
internal fun moundNote(n: Normal): String {
    val dots =
        stringResource(
            when (n.time) {
                DayTime.DAY -> R.string.health_mound_days
                DayTime.MORNING -> R.string.health_mound_mornings
                DayTime.EVENING -> R.string.health_mound_evenings
            },
        )
    return if (n.rough) dots + " " + stringResource(R.string.health_mound_rough, n.days.size) else dots
}

@Composable
internal fun todayWord(time: DayTime): String = stringResource(todayLabel(time))

internal fun todayLabel(time: DayTime): Int =
    when (time) {
        DayTime.DAY -> R.string.health_when_today
        DayTime.MORNING -> R.string.health_when_morning
        DayTime.EVENING -> R.string.health_when_evening
    }

private fun DrawScope.text(
    t: TextLayoutResult,
    centre: Float,
    top: Float,
) = drawText(t, topLeft = Offset((centre - t.size.width / 2).coerceIn(0f, maxOf(0f, size.width - t.size.width)), top))

/** The own days piled up by value, the range behind them and today on top of its column. */
@Composable
internal fun MoundView(
    n: Normal,
    modifier: Modifier = Modifier,
) {
    val usual = n.usual ?: return
    val c = Cp.colors
    val m = moundOf(n)
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.bodySmall
    val label = MaterialTheme.typography.titleSmall
    val now = n.today?.let { measurer.measure(todayWord(n.time) + " " + normalText(n.metric, it, exact = true), label.copy(color = c.labelPrimary)) }
    val low = measurer.measure(normalText(n.metric, usual.low), small.copy(color = c.labelSecondary))
    val high = measurer.measure(normalText(n.metric, usual.high), small.copy(color = c.labelSecondary))
    val own = measurer.measure(stringResource(R.string.health_own_band), small.copy(color = c.labelTertiary))
    val desc = stringResource(R.string.health_mound_desc, n.days.size, normalText(n.metric, usual.low), normalText(n.metric, usual.high))
    Canvas(modifier.fillMaxWidth().padding(top = Space.sm).height(208.dp).semantics { contentDescription = desc }) {
        val width = size.width / m.columns.size
        val base = size.height - low.size.height - 10.dp.toPx()
        val head = (now?.size?.height ?: 0) + 6.dp.toPx()
        // A tall pile gets smaller dots, so that it never reaches the words above it.
        val room = (base - head) / (m.tallest + 1)
        val pitch = minOf(width, room, 17.dp.toPx())
        val r = pitch / 2 - 1.dp.toPx()

        fun x(i: Int) = axis(i + 0.5f, m.columns.size, size.width)

        fun y(row: Int) = axis(row + 0.5f, 1, base - pitch - 2.dp.toPx(), base - 2.dp.toPx())
        val inside = m.columns.indices.filter { m.columns[it].inside }
        val left = x(inside.first()) - width / 2
        val right = x(inside.last()) + width / 2
        drawRoundRect(c.accent.copy(alpha = BAND), Offset(left, 0f), Size(right - left, base), CornerRadius(12.dp.toPx()))
        drawLine(c.borderStrong, Offset(0f, base), Offset(size.width, base), 1.4.dp.toPx())
        drawLine(c.accent, Offset(left, base), Offset(right, base), 3.dp.toPx(), StrokeCap.Round)
        m.columns.forEachIndexed { i, col ->
            repeat(col.count) { row -> day(col.inside, Offset(x(i), y(row)), r, c) }
        }
        if (now != null) {
            val i = m.columnOf(n.today)
            val at = Offset(x(i), y(m.columns[i].count))
            drawLine(c.labelPrimary, Offset(at.x, head), Offset(at.x, at.y - r), 1.6.dp.toPx())
            drawCircle(c.bgBase, r + 3.dp.toPx(), at)
            drawCircle(c.labelPrimary, r + 1.dp.toPx(), at)
            text(now, at.x, 2.dp.toPx())
        }
        edges(low, high, own, left, right, base + 8.dp.toPx())
    }
}

/** The two ends of the range under their edges; the words between them only where they fit. */
private fun DrawScope.edges(
    low: TextLayoutResult,
    high: TextLayoutResult,
    own: TextLayoutResult,
    left: Float,
    right: Float,
    top: Float,
) {
    val gap = 8.dp.toPx()
    val touching = right - left < (low.size.width + high.size.width) / 2 + gap
    val lowAt = if (touching) (left + right) / 2 - low.size.width / 2 - gap else left
    val highAt = if (touching) (left + right) / 2 + high.size.width / 2 + gap else right
    text(low, lowAt, top)
    text(high, highAt, top)
    val free = highAt - lowAt - (low.size.width + high.size.width) / 2
    if (free > own.size.width + 2 * gap) text(own, (lowAt + highAt) / 2, top)
}

private fun DrawScope.day(
    inside: Boolean,
    at: Offset,
    r: Float,
    c: CpColors,
) {
    if (inside) {
        drawCircle(c.accent.copy(alpha = IN_BAND), r, at)
    } else {
        val line = minOf(1.8.dp.toPx(), r / 2)
        drawCircle(c.labelTertiary, r - line / 2, at, style = Stroke(line))
    }
}

/** Ten places for the first ten days: the recorded ones at their height, the missing ones empty. */
@Composable
internal fun FewDays(n: Normal) {
    val c = Cp.colors
    val values = (n.days.map { it.second } + listOfNotNull(n.today)).takeLast(Deviations.MIN_DAYS)
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelMedium.copy(color = c.labelPrimary)
    val texts = values.map { measurer.measure(normalText(n.metric, it, exact = true), style) }
    val desc = fewSentence(n)
    Canvas(Modifier.fillMaxWidth().padding(top = Space.sm).height(112.dp).semantics { contentDescription = desc }) {
        val step = size.width / Deviations.MIN_DAYS
        val r = minOf(8.dp.toPx(), step / 3)
        val top = (texts.maxOfOrNull { it.size.height } ?: 0) + r + 6.dp.toPx()
        val floor = size.height - r - 8.dp.toPx()
        val lo = values.minOrNull() ?: 0.0
        val span = (values.maxOrNull() ?: 0.0) - lo

        fun y(v: Double) = axis(v, span, top, floor, lo)
        drawLine(c.borderStrong, Offset(0f, size.height), Offset(size.width, size.height), 1.4.dp.toPx())
        for (i in 0 until Deviations.MIN_DAYS) {
            val x = axis(i + 0.5f, Deviations.MIN_DAYS, size.width)
            if (i < values.size) {
                val at = Offset(x, y(values[i]))
                drawCircle(if (i == values.lastIndex) c.labelPrimary else c.accent, r, at)
                text(texts[i], x, at.y - r - texts[i].size.height - 2.dp.toPx())
            } else {
                val dash = PathEffect.dashPathEffect(floatArrayOf(2.dp.toPx(), 4.dp.toPx()))
                drawCircle(c.labelTertiary, r, Offset(x, (top + floor) / 2), style = Stroke(1.6.dp.toPx(), pathEffect = dash))
            }
        }
    }
}

/** The same ruler in a tile: the thick part is always the own range, the dot is today. */
@Composable
internal fun RangeStrip(n: Normal?) {
    val at = n?.position ?: return
    // The day is not over: few steps by noon would stand far below the range and mean nothing.
    if (n.metric == HealthMetric.STEPS && at < 0) return
    val c = Cp.colors
    Canvas(Modifier.fillMaxWidth().padding(vertical = Space.xs).height(14.dp)) {
        val y = size.height / 2
        val r = 5.4.dp.toPx()
        drawLine(c.borderStrong, Offset(r, y), Offset(size.width - r, y), 2.dp.toPx(), StrokeCap.Round)
        drawLine(c.accent.copy(alpha = 0.6f), Offset(size.width / 4, y), Offset(size.width * 3 / 4, y), 6.dp.toPx(), StrokeCap.Round)
        val dot = Offset(axis(at, 4, size.width, origin = -2).coerceIn(r, size.width - r), y)
        drawCircle(c.bgLayer1, r + 2.dp.toPx(), dot)
        drawCircle(if (n.outside) c.warn else c.labelPrimary, r, dot)
    }
}

/** The weeks on the left, the same days piled up on the right; one ruler for both. */
@Composable
internal fun WeeksView(
    n: Normal,
    today: LocalDate,
) {
    val usual = n.usual ?: return
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.bodySmall
    val locale = LocalConfiguration.current.locales[0]
    val day = DateTimeFormatter.ofPattern("d MMM", locale)
    val low = measurer.measure(normalText(n.metric, usual.low), small.copy(color = c.labelSecondary))
    val high = measurer.measure(normalText(n.metric, usual.high), small.copy(color = c.labelSecondary))
    val now = n.today?.let { measurer.measure(normalText(n.metric, it, exact = true), MaterialTheme.typography.titleSmall.copy(color = c.labelPrimary)) }
    val from = measurer.measure(day.format(today.minusDays(Deviations.WINDOW)), small.copy(color = c.labelTertiary))
    val to = measurer.measure(stringResource(R.string.health_when_today), small.copy(color = c.labelPrimary))
    val m = moundOf(n)
    val desc = stringResource(R.string.health_mound_desc, n.days.size, normalText(n.metric, usual.low), normalText(n.metric, usual.high))
    Canvas(Modifier.fillMaxWidth().padding(top = Space.md).height(236.dp).semantics { contentDescription = desc }) {
        val foot = size.height - from.size.height - 6.dp.toPx()
        val row = foot / m.columns.size

        fun y(v: Double) = axis(v, m.step * m.columns.size, 0f, foot, m.start)
        val left = maxOf(low.size.width, high.size.width) + 10.dp.toPx()
        val line = left + (size.width - left) * WEEKS_SHARE

        fun x(d: LocalDate) = axis(ChronoUnit.DAYS.between(d, today), Deviations.WINDOW - 1, left, line - 14.dp.toPx(), 1)
        val top = y(usual.high)
        drawRect(c.accent.copy(alpha = BAND), Offset(left - 4.dp.toPx(), top), Size(line - left + 4.dp.toPx(), y(usual.low) - top))
        n.days.forEach { (d, v) ->
            drawCircle(if (v in usual.low..usual.high) c.accent else c.labelTertiary, 2.8.dp.toPx(), Offset(x(d), y(v)))
        }
        val side = line + 14.dp.toPx()
        val pitch = minOf(row, (size.width - side) / maxOf(m.tallest, 1), 10.dp.toPx())
        m.columns.forEachIndexed { i, col ->
            repeat(col.count) { k -> day(col.inside, Offset(side + pitch * (k + 0.5f), foot - row * (i + 0.5f)), pitch / 2 - 0.6.dp.toPx(), c) }
        }
        drawLine(c.labelPrimary, Offset(line, 0f), Offset(line, foot), 1.6.dp.toPx())
        if (now != null) {
            val at = Offset(line, y(n.today))
            drawCircle(c.bgBase, 9.dp.toPx(), at)
            drawCircle(c.labelPrimary, 7.dp.toPx(), at)
            drawText(now, topLeft = Offset(line - now.size.width - 12.dp.toPx(), (at.y - now.size.height - 4.dp.toPx()).coerceAtLeast(0f)))
        }
        val gap = low.size.height.toFloat()
        val highAt = top - high.size.height / 2
        drawText(high, topLeft = Offset(0f, highAt))
        drawText(low, topLeft = Offset(0f, maxOf(y(usual.low) - low.size.height / 2, highAt + gap)))
        drawText(from, topLeft = Offset(left, foot + 6.dp.toPx()))
        text(to, line, foot + 6.dp.toPx())
    }
}

private const val WEEKS_SHARE = 0.68f
