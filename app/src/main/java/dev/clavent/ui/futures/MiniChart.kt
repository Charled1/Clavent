package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.futures.Drawing
import dev.clavent.futures.Side
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlin.math.max

/**
 * The chart as a sentence: "Entry 100; stop 95; take profit 110; last trend up". The trend compares the
 * last drawn point with the first; without a drawn path only the levels are named.
 */
internal fun miniChartSummary(
    entry: Double,
    stop: Double,
    tp: Double,
    pathValues: List<Double>,
    labels: MiniChartLabels,
): String {
    val entryText = fmtValue(entry)
    val stopText = fmtValue(stop)
    val tpText = fmtValue(tp)
    if (pathValues.size < 2) return String.format(labels.levels, entryText, stopText, tpText)
    val trend =
        when {
            pathValues.last() > pathValues.first() -> labels.trendUp
            pathValues.last() < pathValues.first() -> labels.trendDown
            else -> labels.trendFlat
        }
    return String.format(labels.withTrend, entryText, stopText, tpText, trend)
}

@Composable
fun MiniChart(
    entry: Double,
    stop: Double,
    tp: Double,
    side: Side,
    drawings: List<Drawing> = emptyList(),
    modifier: Modifier = Modifier,
) {
    val entryColor = Cp.colors.labelPrimary
    val stopColor = Cp.colors.error
    val tpColor = Cp.colors.success
    val gridColor = Cp.colors.border
    val labelColor = Cp.colors.accent
    val summary =
        miniChartSummary(
            entry,
            stop,
            tp,
            drawings.flatMap { drawing -> drawing.points.map { it.second } },
            MiniChartLabels(
                levels = stringResource(R.string.cockpit_chart_levels),
                withTrend = stringResource(R.string.cockpit_chart_summary),
                trendUp = stringResource(R.string.cockpit_trend_up),
                trendDown = stringResource(R.string.cockpit_trend_down),
                trendFlat = stringResource(R.string.cockpit_trend_flat),
            ),
        )
    Canvas(modifier.fillMaxWidth().height(160.dp).semantics { contentDescription = summary }) {
        val values = listOf(entry, stop, tp) + drawings.flatMap { it.points.map { point -> point.second } }
        val low = values.minOrNull() ?: 0.0
        val high = values.maxOrNull() ?: 1.0
        val span = max(high - low, 0.0001)

        fun y(value: Double) = axis(value, span, 0f, size.height, low)
        drawLine(gridColor, Offset(0f, size.height / 2f), Offset(size.width, size.height / 2f), strokeWidth = 1f)
        drawLine(entryColor, Offset(0f, y(entry)), Offset(size.width, y(entry)), strokeWidth = 3f)
        // Stop and take profit differ by dash pattern as well as colour, so the levels survive colour-blindness.
        levelLine(stopColor, y(stop), PathEffect.dashPathEffect(floatArrayOf(Space.sm.toPx(), Space.xs.toPx())))
        levelLine(tpColor, y(tp), PathEffect.dashPathEffect(floatArrayOf(Space.xxs.toPx(), Space.xs.toPx())))
        drawings.forEach { drawing ->
            if (drawing.points.size >= 2) {
                val times = drawing.points.map { it.first }
                val timeSpan = max(times.max() - times.min(), 1L)
                for (i in 0 until drawing.points.lastIndex) {
                    val a = drawing.points[i]
                    val b = drawing.points[i + 1]
                    drawLine(
                        entryColor,
                        Offset(((a.first - times.min()).toFloat() / timeSpan) * size.width, y(a.second)),
                        Offset(((b.first - times.min()).toFloat() / timeSpan) * size.width, y(b.second)),
                        strokeWidth = 2f,
                    )
                }
            }
        }
        drawCircle(labelColor, radius = 3f, center = Offset(size.width - 8f, y(if (side == Side.LONG) tp else stop)))
    }
}

private fun DrawScope.levelLine(
    color: Color,
    y: Float,
    pathEffect: PathEffect?,
) {
    drawLine(color, Offset(0f, y), Offset(size.width, y), strokeWidth = 3f, pathEffect = pathEffect)
}
