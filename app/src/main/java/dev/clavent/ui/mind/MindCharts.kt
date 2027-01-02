package dev.clavent.ui.mind

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.proactive.R
import dev.clavent.signal.DayValue
import dev.clavent.signal.Deviations
import dev.clavent.signal.LinkView
import dev.clavent.signal.Measure
import dev.clavent.signal.Outlook
import dev.clavent.signal.RulerRow
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import java.time.LocalDate
import kotlin.math.abs

private const val FAN_ALPHA = 0.24f
private const val BAND_ALPHA = 0.08f
private val rulerRow = 38.dp
private val nameWidth = 104.dp
private val valueWidth = 96.dp
private val dot = 5.dp

/** Every area on one scale: the band is the user's own normal, so a glance down the dots says what is unusual today. */
@Composable
internal fun Ruler(
    rows: List<RulerRow>,
    look: MindLook,
) {
    Column(Modifier.fillMaxWidth()) {
        rows.forEachIndexed { i, row -> RulerLine(row, look, first = i == 0, last = i == rows.lastIndex) }
    }
}

@Composable
private fun RulerLine(
    row: RulerRow,
    look: MindLook,
    first: Boolean,
    last: Boolean,
) {
    val c = Cp.colors
    val value = row.value?.let { look.amount(it, row.measure) } ?: stringResource(R.string.mind_no_record)
    val position = row.position
    val spoken =
        stringResource(
            when {
                position == null -> R.string.mind_ruler_unknown
                row.unfinished -> R.string.mind_ruler_open
                !row.outside -> R.string.mind_ruler_inside
                position > 0 -> R.string.mind_ruler_above
                else -> R.string.mind_ruler_below
            },
            row.name,
            value,
        )
    val learning = row.days < Deviations.MIN_DAYS
    Row(
        Modifier.fillMaxWidth().heightIn(min = rulerRow).clearAndSetSemantics { contentDescription = spoken },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            row.name,
            Modifier.width(nameWidth).padding(end = Space.sm),
            style = MaterialTheme.typography.bodyMedium,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(Modifier.weight(1f).height(rulerRow), contentAlignment = Alignment.Center) {
            Canvas(Modifier.fillMaxWidth().height(rulerRow)) {
                fun x(p: Double) = axis(p, 2 * Deviations.LIMIT, size.width - dot.toPx(), dot.toPx(), -Deviations.LIMIT)
                val left = x(-Deviations.EDGE)
                val right = x(Deviations.EDGE)
                val r = 10.dp.toPx()
                // The band runs through all rows; only its two ends are rounded.
                val top = CornerRadius(if (first) r else 0f)
                val bottom = CornerRadius(if (last) r else 0f)
                val band = Path().apply { addRoundRect(RoundRect(Rect(left, 0f, right, size.height), top, top, bottom, bottom)) }
                drawPath(band, c.labelPrimary, alpha = BAND_ALPHA)
                if (position != null || !learning) {
                    drawLine(c.borderStrong, Offset(x(0.0), 0f), Offset(x(0.0), size.height), 1.dp.toPx())
                }
                val y = size.height / 2
                if (position == null) {
                    if (!learning) {
                        drawLine(
                            c.labelCaption,
                            Offset(left + r, y),
                            Offset(right - r, y),
                            1.5.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 5.dp.toPx())),
                        )
                    }
                } else {
                    val color = if (row.outside) c.warn else c.accentText
                    if (row.outside) {
                        drawLine(color, Offset(if (position > 0) right else left, y), Offset(x(position), y), 2.dp.toPx(), StrokeCap.Round)
                    }
                    if (row.unfinished) {
                        drawCircle(color, dot.toPx() - 1.dp.toPx(), Offset(x(position), y), style = Stroke(2.dp.toPx()))
                    } else {
                        drawCircle(color, dot.toPx(), Offset(x(position), y))
                    }
                }
            }
            if (position == null && learning) {
                Text(
                    stringResource(R.string.mind_ruler_days, row.days),
                    style = MaterialTheme.typography.labelSmall,
                    color = c.labelTertiary,
                )
            }
        }
        Text(
            value,
            Modifier.width(valueWidth).padding(start = Space.sm),
            style = MaterialTheme.typography.bodyMedium,
            color = if (row.value == null) c.labelTertiary else c.labelPrimary,
            textAlign = TextAlign.End,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** The balance as a widening range; payments are ticks on the floor, listed under it. */
@Composable
internal fun OutlookChart(
    outlook: Outlook,
    look: MindLook,
    today: LocalDate,
) {
    val c = Cp.colors
    val days = outlook.days
    if (days.isEmpty()) return
    val lows = listOf(outlook.now) + days.map { it.low }
    val mids = listOf(outlook.now) + days.map { it.mid }
    val highs = listOf(outlook.now) + days.map { it.high }
    val all = lows + highs + 0.0
    Column(Modifier.fillMaxWidth().clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Canvas(Modifier.fillMaxWidth().height(132.dp)) {
            val pad = 6.dp.toPx()
            val floor = size.height - 8.dp.toPx()

            fun x(i: Int) = axis(i, (lows.size - 1).coerceAtLeast(1), size.width - pad, pad)

            fun y(v: Double) = pad + (floor - 2 * pad) * (1 - along(v, all))
            drawLine(
                c.borderStrong,
                Offset(0f, y(0.0)),
                Offset(size.width, y(0.0)),
                1.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())),
            )
            val fan =
                Path().apply {
                    moveTo(x(0), y(highs[0]))
                    highs.forEachIndexed { i, v -> lineTo(x(i), y(v)) }
                    lows.indices.reversed().forEach { i -> lineTo(x(i), y(lows[i])) }
                    close()
                }
            drawPath(fan, c.accent, alpha = FAN_ALPHA)
            val line = Path().apply { mids.forEachIndexed { i, v -> if (i == 0) moveTo(x(0), y(v)) else lineTo(x(i), y(v)) } }
            drawPath(line, c.accentText, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
            drawCircle(c.accentText, 4.dp.toPx(), Offset(x(0), y(mids[0])))
            for (p in outlook.payments) {
                val i = days.indexOfFirst { it.day == p.day }
                if (i >= 0) {
                    drawLine(c.labelSecondary, Offset(x(i + 1), floor), Offset(x(i + 1), size.height), 2.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(stringResource(R.string.mind_side_today), look.words.shortDay(days.last().day)).forEach {
                Text(it, style = MaterialTheme.typography.labelMedium, color = c.labelTertiary)
            }
        }
    }
    val next = outlook.payments.filter { it.day > today }.take(PAYMENTS)
    Column(Modifier.fillMaxWidth()) {
        next.forEach { p ->
            Row(Modifier.fillMaxWidth().heightIn(min = 30.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    look.words.shortDay(p.day),
                    Modifier.width(72.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelTertiary,
                )
                Text(
                    p.label,
                    Modifier.weight(1f).padding(end = Space.sm),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    look.amount(p.amount, Measure.LIRA),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelPrimary,
                )
            }
        }
    }
}

private const val PAYMENTS = 4

/** Two rows of days on one scale, each day a dot, the middle of each row a mark: the gap is the finding. */
@Composable
internal fun LinkDots(
    link: LinkView,
    look: MindLook,
) {
    val c = Cp.colors
    val all = link.low + link.high
    Column(Modifier.fillMaxWidth().clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        listOf(R.string.mind_link_high to link.high, R.string.mind_link_low to link.low).forEach { (label, values) ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(label, link.cause),
                    Modifier.width(LINK_LABEL).padding(end = Space.sm),
                    style = MaterialTheme.typography.bodySmall,
                    color = c.labelSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Canvas(Modifier.weight(1f).height(34.dp)) {
                    val pad = 6.dp.toPx()

                    fun x(v: Double) = pad + (size.width - 2 * pad) * along(v, all)
                    val y = size.height / 2
                    drawLine(c.borderStrong, Offset(0f, y), Offset(size.width, y), 1.dp.toPx())
                    val color = if (values === link.high) c.accentText else c.labelSecondary
                    values.forEach { drawCircle(color, 4.dp.toPx(), Offset(x(it), y), alpha = 0.6f) }
                    val m = x(middle(values))
                    drawLine(color, Offset(m, y - 13.dp.toPx()), Offset(m, y + 13.dp.toPx()), 3.dp.toPx(), StrokeCap.Round)
                }
            }
        }
        Row(Modifier.fillMaxWidth().padding(start = LINK_LABEL), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(all.min(), all.max()).forEach {
                Text(look.amount(it, link.measure), style = MaterialTheme.typography.labelMedium, color = c.labelTertiary)
            }
        }
    }
}

private val LINK_LABEL = 112.dp

/** One mark per finished forecast: filled when it held, an outline when it did not. */
@Composable
internal fun HitMarks(marks: List<Boolean>) {
    val c = Cp.colors
    val spoken = stringResource(R.string.mind_hits_a11y, marks.size, marks.count { it })
    Row(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = spoken },
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        marks.forEach { hit ->
            Canvas(Modifier.weight(1f, fill = false).width(24.dp).height(24.dp)) {
                val r = CornerRadius(5.dp.toPx())
                if (hit) {
                    drawRoundRect(c.success, cornerRadius = r)
                } else {
                    val w = 1.5.dp.toPx()
                    drawRoundRect(c.labelTertiary, Offset(w / 2, w / 2), Size(size.width - w, size.height - w), r, Stroke(w))
                }
            }
        }
    }
}

/** The last four weeks day by day over the range they used to stay in; the days that moved are amber. */
@Composable
internal fun DayBars(
    values: List<DayValue>,
    low: Double?,
    high: Double?,
    changed: Set<LocalDate>,
    look: MindLook,
) {
    if (values.isEmpty()) return
    val c = Cp.colors
    val first = values.minOf { it.day }
    val last = values.maxOf { it.day }
    val count = (last.toEpochDay() - first.toEpochDay()).toInt() + 1
    val top = maxOf(values.maxOf { abs(it.value) }, abs(high ?: 0.0), 1e-9)
    val signed = values.any { it.value < 0 }
    Column(Modifier.fillMaxWidth().clearAndSetSemantics {}, verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            val zero = if (signed) size.height / 2 else size.height
            val unit = zero / top

            fun y(v: Double) = (zero - v * unit).toFloat()
            if (low != null && high != null) {
                val from = y(high)
                val tall = maxOf(y(low) - from, 2.dp.toPx())
                drawRoundRect(c.labelPrimary, Offset(0f, from), Size(size.width, tall), CornerRadius(6.dp.toPx()), alpha = BAND_ALPHA)
            }
            val step = size.width / count
            val wide = (step - 2.dp.toPx()).coerceIn(1.dp.toPx(), 14.dp.toPx())
            for (v in values) {
                val i = (v.day.toEpochDay() - first.toEpochDay()).toInt()
                val a = y(v.value)
                val tall = maxOf(abs(zero - a), 2.dp.toPx()).toFloat()
                drawRoundRect(
                    if (v.day in changed) c.warn else c.accentText,
                    Offset(i * step + (step - wide) / 2, if (v.value >= 0) (zero - tall).toFloat() else zero.toFloat()),
                    Size(wide, tall),
                    CornerRadius(minOf(3.dp.toPx(), wide / 2)),
                )
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf(first, last).forEach {
                Text(look.words.shortDay(it), style = MaterialTheme.typography.labelMedium, color = c.labelTertiary)
            }
        }
    }
}

/** One side of the priority, 0..1. */
@Composable
internal fun SideBar(value: Double) {
    val c = Cp.colors
    Box(Modifier.fillMaxWidth().height(8.dp).clip(CircleShape).background(c.labelPrimary.copy(alpha = BAND_ALPHA))) {
        Box(
            Modifier.fillMaxWidth(value.toFloat().coerceIn(0f, 1f)).height(8.dp)
                .background(c.accentText, RoundedCornerShape(4.dp)),
        )
    }
}
