package dev.clavent.budget.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.budget.Due
import dev.clavent.budget.Money
import dev.clavent.money.CycleOutlook
import dev.clavent.money.PastDay
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import java.time.LocalDate
import java.time.temporal.ChronoUnit

internal val KURUS: Double get() = Money.one.toDouble()

/** How strongly the uncertain part of a chart is filled. */
internal const val FAN = 0.22f

/** Where values sit on a chart; always holds zero, because zero is what the money must not reach. */
internal class MoneyScale(
    values: List<Double>,
    private val top: Float,
    private val bottom: Float,
) {
    private val high = (values.maxOrNull() ?: 0.0).coerceAtLeast(1.0)
    private val low = minOf(values.minOrNull() ?: 0.0, 0.0)

    fun y(v: Double): Float = axis(v, high - low, top, bottom, low)
}

/** Text inside a chart; [align] says which part of it stands on [at], and it never leaves the canvas. */
internal fun DrawScope.label(
    measurer: TextMeasurer,
    text: String,
    style: TextStyle,
    at: Offset,
    align: Float = 0f,
) {
    val box = measurer.measure(text, style, maxLines = 1, softWrap = false)
    val x = (at.x - box.size.width * align).coerceIn(0f, (size.width - box.size.width).coerceAtLeast(0f))
    drawText(box, topLeft = Offset(x, (at.y - box.size.height / 2f).coerceIn(0f, (size.height - box.size.height).coerceAtLeast(0f))))
}

internal fun linePath(points: List<Offset>): Path = Path().apply { points.forEachIndexed { i, p -> if (i == 0) moveTo(p.x, p.y) else lineTo(p.x, p.y) } }

internal fun areaPath(
    upper: List<Offset>,
    lower: List<Offset>,
): Path =
    linePath(upper).apply {
        lower.asReversed().forEach { lineTo(it.x, it.y) }
        close()
    }

internal fun DrawScope.dash(
    on: Float,
    off: Float,
): PathEffect = PathEffect.dashPathEffect(floatArrayOf(on.dp.toPx(), off.dp.toPx()))

internal fun DrawScope.lineStroke(effect: PathEffect? = null) = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect)

/** Everything the line from the last pay to the next one is drawn from. */
internal class CycleLine(
    val start: LocalDate,
    val today: LocalDate,
    val next: LocalDate,
    val past: List<PastDay>,
    val now: CycleOutlook,
    val trial: CycleOutlook?,
    val dues: List<Due>,
) {
    val length = ChronoUnit.DAYS.between(start, next).toInt().coerceAtLeast(1)
    val balance = past.lastOrNull()?.balance ?: 0
    val coming = now.forecast?.days.orEmpty()
    val tried = trial?.forecast?.days

    fun day(i: Int): LocalDate = start.plusDays(i.toLong())

    /** The balance of a day: written down, or the middle of what is likely; null where nothing is known. */
    fun at(i: Int): Long? {
        val d = day(i)
        return if (d <= today) past.firstOrNull { it.day == d }?.balance else (tried ?: coming).firstOrNull { it.date == d }?.let { (it.mid * KURUS).toLong() }
    }
}

/** From the last pay to the next one: what was, what is likely, and what the trial would make of it. A finger reads any day. */
@Composable
internal fun CycleChart(
    data: CycleLine,
    pay: String?,
    look: MoneyLook,
) {
    val c = Cp.colors
    val measurer = rememberTextMeasurer()
    val small = MaterialTheme.typography.labelMedium.copy(color = c.labelTertiary)
    val strong = MaterialTheme.typography.labelLarge.copy(color = c.labelPrimary)
    var picked by remember(data.start, data.today) { mutableStateOf<Int?>(null) }
    val todayWord = stringResource(R.string.money_today)
    val spoken = stringResource(R.string.money_chart_spoken, look.lira(data.balance))
    Column(Modifier.fillMaxWidth().padding(top = Space.md)) {
        Canvas(
            Modifier.fillMaxWidth().height(208.dp).clearAndSetSemantics { contentDescription = spoken }.pointerInput(data.start, data.length) {
                fun at(x: Float) = (x / size.width * data.length).toInt().coerceIn(0, data.length - 1)
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    picked = at(down.position.x)
                    // Only a sideways drag belongs to the chart; up and down still scrolls the page.
                    val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() }
                    if (drag != null) {
                        horizontalDrag(drag.id) {
                            picked = at(it.position.x)
                            it.consume()
                        }
                    }
                }
            },
        ) {
            val floor = size.height - 34.dp.toPx()
            val pad = 6.dp.toPx()
            val balance = data.balance / KURUS
            val lows = data.coming.map { it.low } + data.tried.orEmpty().map { it.mid }
            val scale = MoneyScale(data.past.map { it.balance / KURUS } + data.coming.map { it.high } + lows + balance, 28.dp.toPx(), floor)

            fun x(d: LocalDate) = axis(ChronoUnit.DAYS.between(data.start, d), data.length, size.width - pad, pad)
            val zero = scale.y(0.0)
            drawLine(c.borderStrong, Offset(0f, zero), Offset(size.width, zero), 1.dp.toPx(), pathEffect = dash(3f, 5f))
            val origin = Offset(x(data.today), scale.y(balance))
            if (data.coming.isNotEmpty()) {
                val high = listOf(origin) + data.coming.map { Offset(x(it.date), scale.y(it.high)) }
                val low = listOf(origin) + data.coming.map { Offset(x(it.date), scale.y(it.low)) }
                drawPath(areaPath(high, low), c.accent, alpha = FAN)
                drawPath(linePath(listOf(origin) + data.coming.map { Offset(x(it.date), scale.y(it.mid)) }), c.accentText, style = lineStroke(dash(1f, 6f)))
            }
            data.tried?.let { days ->
                drawPath(linePath(listOf(origin) + days.map { Offset(x(it.date), scale.y(it.mid)) }), c.warn, style = lineStroke())
            }
            drawPath(linePath(data.past.map { Offset(x(it.day), scale.y(it.balance / KURUS)) }), c.accentText, style = lineStroke())
            if (pay != null) {
                val at = size.width - pad
                drawLine(c.success, Offset(at, floor), Offset(at, 30.dp.toPx()), 2.5.dp.toPx(), StrokeCap.Round)
                label(measurer, pay, small.copy(color = c.labelSecondary), Offset(at - 8.dp.toPx(), 36.dp.toPx()), 1f)
            }
            for (d in data.dues) {
                drawLine(c.labelSecondary, Offset(x(d.day), floor + 5.dp.toPx()), Offset(x(d.day), floor + 13.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
            }
            drawCircle(c.bgBase, 8.dp.toPx(), origin)
            drawCircle(c.labelPrimary, 5.5.dp.toPx(), origin)
            label(measurer, look.lira(data.balance), strong, origin - Offset(0f, 18.dp.toPx()), 0.5f)
            val y = size.height - 8.dp.toPx()
            label(measurer, look.short(data.start), small, Offset(0f, y))
            label(measurer, look.short(data.next), small, Offset(size.width, y), 1f)
            // Next to either end the word would lie on the dates.
            if ((x(data.today) / size.width) in 0.22f..0.78f) label(measurer, todayWord, small, Offset(x(data.today), y), 0.5f)
            picked?.let { i ->
                val v = data.at(i) ?: return@let
                val at = Offset(x(data.day(i)), scale.y(v / KURUS))
                drawLine(c.labelPrimary, Offset(at.x, 8.dp.toPx()), Offset(at.x, floor), 1.dp.toPx())
                drawCircle(c.labelPrimary, 5.dp.toPx(), at)
            }
        }
        MoneyNote(picked?.let { i -> data.at(i)?.let { dayText(data, i, it, look) } } ?: stringResource(R.string.money_chart_hint))
    }
}

@Composable
private fun dayText(
    data: CycleLine,
    i: Int,
    sum: Long,
    look: MoneyLook,
): String {
    val d = data.day(i)
    if (d <= data.today) {
        return stringResource(R.string.money_chart_day, look.weekday(d), look.lira(sum), look.lira(data.past.firstOrNull { it.day == d }?.spent ?: 0))
    }
    val leaving = data.dues.filter { it.day == d }.joinToString { "${it.label} ${look.lira(it.amount)}" }
    return if (leaving.isEmpty()) {
        stringResource(R.string.money_chart_day_next, look.weekday(d), look.about(sum))
    } else {
        stringResource(R.string.money_chart_day_due, look.weekday(d), look.about(sum), leaving)
    }
}
