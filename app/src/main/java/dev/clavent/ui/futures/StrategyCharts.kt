package dev.clavent.ui.futures

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlin.math.abs

/** A stretch of a running total in its own colour; [points] start at zero and continue where the stretch before ended. */
internal class CurvePart(
    val points: List<Double>,
    val tone: Color,
)

/** Where each part ends, as a share of the width. Every part keeps a minimum, so a young live part stays visible. */
internal fun partEnds(sizes: List<Int>): List<Float> {
    val weights = sizes.map { (it - 1).coerceAtLeast(0).toFloat() }
    val total = weights.sum().coerceAtLeast(1f)
    val shares = weights.map { maxOf(it / total, MIN_SHARE) }
    return shares.runningReduce { a, b -> a + b }.map { it / shares.sum() }
}

/** A running total in R over a dashed zero line. Several parts are split by a hairline; the last one ends in a dot. */
@Composable
internal fun StrategyCurve(
    parts: List<CurvePart>,
    description: String,
    modifier: Modifier = Modifier,
    height: Dp = 64.dp,
    fill: Boolean = false,
) {
    val c = Cp.colors
    Canvas(modifier.fillMaxWidth().height(height).semantics { contentDescription = description }) {
        val starts = parts.runningFold(0.0) { at, part -> at + (part.points.lastOrNull() ?: 0.0) }
        val values = parts.flatMapIndexed { i, part -> part.points.map { it + starts[i] } } + 0.0
        val low = values.min()
        val span = (values.max() - low).takeIf { it > 0 } ?: 1.0
        val inset = DOT.toPx() * 2
        val area = size.height - 2 * inset
        val right = size.width - inset
        val ends = partEnds(parts.map { it.points.size })

        fun y(value: Double) = axis(value, span, inset, inset + area, low)
        drawLine(
            c.borderStrong,
            Offset(0f, y(0.0)),
            Offset(size.width, y(0.0)),
            1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 4.dp.toPx())),
        )
        parts.forEachIndexed { i, part ->
            val from = if (i == 0) 0f else ends[i - 1] * right
            val to = ends[i] * right
            if (i > 0) drawLine(c.borderStrong, Offset(from, 0f), Offset(from, size.height), 1.dp.toPx())
            if (part.points.size < 2) return@forEachIndexed
            val line = Path()
            part.points.forEachIndexed { k, value ->
                val x = from + (to - from) * k / (part.points.size - 1)
                if (k == 0) line.moveTo(x, y(value + starts[i])) else line.lineTo(x, y(value + starts[i]))
            }
            if (fill) {
                val under =
                    Path().apply {
                        addPath(line)
                        lineTo(to, y(0.0))
                        lineTo(from, y(0.0))
                        close()
                    }
                drawPath(under, Brush.verticalGradient(listOf(part.tone.copy(alpha = 0.32f), part.tone.copy(alpha = 0.02f))))
            }
            drawPath(line, part.tone, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        val last = parts.indexOfLast { it.points.size >= 2 }
        if (last >= 0) {
            val end = Offset(ends[last] * right, y(starts[last + 1]))
            drawCircle(parts[last].tone.copy(alpha = 0.25f), DOT.toPx() * 2, end)
            drawCircle(parts[last].tone, DOT.toPx(), end)
        }
    }
}

/**
 * The average against what luck alone explains. The zone reaches from minus to plus [needed]; a dot past its right edge
 * is the proof a strategy has to bring. The line through the dot is its own uncertainty.
 */
@Composable
internal fun LuckGauge(
    average: Double,
    error: Double,
    needed: Double,
) {
    val c = Cp.colors
    val locale = LocalConfiguration.current.locales[0]
    val label = fmtR(average, locale)
    val proven = average >= needed
    val reach = maxOf(needed * 1.6, abs(average) + error * 1.4)
    val description = stringResource(R.string.strategy_gauge_text, label, fmtR(needed, locale))
    Column(
        Modifier.fillMaxWidth().clearAndSetSemantics { contentDescription = description },
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Text(
                label,
                Modifier.centredAt(maxWidth * ((average + reach) / (2 * reach)).toFloat(), maxWidth),
                style = MaterialTheme.typography.labelLarge,
                color = if (proven) c.accentText else c.labelPrimary,
            )
        }
        Canvas(Modifier.fillMaxWidth().height(28.dp)) {
            fun x(value: Double) = axis(value, 2 * reach, size.width, origin = -reach)
            val tone = if (proven) c.accent else c.labelSecondary
            val middle = size.height / 2
            val corner = CornerRadius(8.dp.toPx())
            val from = Offset(x(-needed), 0f)
            val zone = Size(x(needed) - x(-needed), size.height)
            drawLine(c.bgModule, Offset(0f, middle), Offset(size.width, middle), 4.dp.toPx(), StrokeCap.Round)
            drawRoundRect(c.bgModule, from, zone, corner)
            drawRoundRect(c.borderStrong, from, zone, corner, Stroke(1.dp.toPx()))
            drawLine(c.labelTertiary, Offset(x(0.0), 4.dp.toPx()), Offset(x(0.0), size.height - 4.dp.toPx()), 1.dp.toPx())
            drawLine(tone, Offset(x(average - error), middle), Offset(x(average + error), middle), 3.dp.toPx(), StrokeCap.Round)
            drawCircle(c.bgLayer1, 7.dp.toPx(), Offset(x(average), middle))
            drawCircle(tone, 5.dp.toPx(), Offset(x(average), middle))
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            Text(
                stringResource(R.string.strategy_gauge_chance),
                Modifier.centredAt(maxWidth / 2, maxWidth),
                style = MaterialTheme.typography.labelSmall,
                color = c.labelTertiary,
            )
        }
    }
}

/** Centres a text on [x] but keeps it inside [width]. */
private fun Modifier.centredAt(
    x: Dp,
    width: Dp,
) = layout { measurable, constraints ->
    val text = measurable.measure(constraints.copy(minWidth = 0))
    val room = (width.roundToPx() - text.width).coerceAtLeast(0)
    layout(width.roundToPx(), text.height) { text.place((x.roundToPx() - text.width / 2).coerceIn(0, room), 0) }
}

/** Target, entry and stop drawn to scale: a target of 3R really is three times as far from the entry as the stop. */
@Composable
internal fun ExitLadder(
    targetR: Double,
    target: String,
    entry: String,
    stop: String,
) {
    val c = Cp.colors
    // The shorter side keeps room for its label; the other follows from it until the card would grow too tall.
    val unit = if (targetR >= 1) LADDER_MIN else LADDER_MIN / targetR.toFloat()
    val below = unit.coerceAtMost(LADDER_MAX)
    val above = (unit * targetR.toFloat()).coerceAtMost(LADDER_MAX)
    val half = LADDER_TEXT / 2
    BoxWithConstraints(Modifier.fillMaxWidth().padding(vertical = Space.xs).height(above + below + LADDER_TEXT)) {
        val labels = maxWidth * LABEL_SHARE
        Canvas(Modifier.fillMaxWidth().height(above + below + LADDER_TEXT)) {
            val left = labels.toPx()
            val top = half.toPx()
            val middle = top + above.toPx()
            val bottom = middle + below.toPx()
            val dash = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx()))
            val strong = 0.18f
            val faint = 0.02f
            val gain = Brush.verticalGradient(listOf(c.success.copy(alpha = strong), c.success.copy(alpha = faint)), top, middle)
            val loss = Brush.verticalGradient(listOf(c.error.copy(alpha = faint), c.error.copy(alpha = strong)), middle, bottom)
            drawRect(gain, Offset(left, top), Size(size.width - left, middle - top))
            drawRect(loss, Offset(left, middle), Size(size.width - left, bottom - middle))
            drawLine(c.success, Offset(left, top), Offset(size.width, top), 2.dp.toPx(), pathEffect = dash)
            drawLine(c.labelPrimary, Offset(left, middle), Offset(size.width, middle), 2.dp.toPx())
            drawLine(c.error, Offset(left, bottom), Offset(size.width, bottom), 2.dp.toPx(), pathEffect = dash)
        }
        LadderLabel(target, c.success, 0.dp)
        LadderLabel(entry, c.labelPrimary, above)
        LadderLabel(stop, c.error, above + below)
    }
}

@Composable
private fun BoxScope.LadderLabel(
    text: String,
    tone: Color,
    y: Dp,
) = Text(
    text,
    Modifier.align(Alignment.TopStart).offset(y = y),
    style = MaterialTheme.typography.labelLarge,
    color = tone,
    maxLines = 1,
)

/** The empty page's picture: candles, a line through them, and the sealed last third. */
@Composable
internal fun SealedHistoryPicture(modifier: Modifier = Modifier) {
    val c = Cp.colors
    val description = stringResource(R.string.strategy_empty_picture)
    Canvas(modifier.fillMaxWidth().height(160.dp).semantics { contentDescription = description }) {
        val step = size.width / (PICTURE.size + 1)
        val seal = size.width * SEAL_FROM
        val dash = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 6.dp.toPx()))
        for (line in 1..3) {
            val y = size.height * line / 4
            drawLine(c.border, Offset(0f, y), Offset(size.width, y), 1.dp.toPx(), pathEffect = dash)
        }

        fun y(level: Float) = axis(level, 1, 0f, size.height)
        PICTURE.zipWithNext().forEachIndexed { i, (open, close) ->
            val x = step * (i + 1)
            if (x > seal - step / 2) return@forEachIndexed
            val top = maxOf(open, close) + 0.02f
            val low = minOf(open, close) - 0.02f
            val body = Offset(x - step * 0.27f, y(top))
            val area = Size(step * 0.54f, y(low) - y(top))
            val corner = CornerRadius(2.dp.toPx())
            drawLine(c.borderStrong, Offset(x, y(top + 0.07f)), Offset(x, y(low - 0.07f)), 2.dp.toPx(), StrokeCap.Round)
            // Solid first, so the wick does not show through the half-transparent line colour.
            drawRoundRect(c.bgLayer1, body, area, corner)
            if (close > open) drawRoundRect(c.borderStrong, body, area, corner, Stroke(2.dp.toPx())) else drawRoundRect(c.borderStrong, body, area, corner)
        }
        val corner = CornerRadius(16.dp.toPx())
        val pane = Offset(seal, 10.dp.toPx())
        val paneArea = Size(size.width - seal - 2.dp.toPx(), size.height - 20.dp.toPx())
        drawRoundRect(c.accentSoft, pane, paneArea, corner)
        drawRoundRect(c.accent.copy(alpha = 0.45f), pane, paneArea, corner, Stroke(1.dp.toPx()))
        val trend =
            Path().apply {
                moveTo(step, y(0.24f))
                cubicTo(size.width * 0.35f, y(0.3f), size.width * 0.45f, y(0.52f), seal, y(0.56f))
                cubicTo(size.width * 0.78f, y(0.62f), size.width * 0.86f, y(0.72f), size.width - step, y(0.76f))
            }
        drawPath(trend, c.accent, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round))
        drawCircle(c.bgLayer1, 6.dp.toPx(), Offset(seal, y(0.56f)))
        drawCircle(c.accent, 6.dp.toPx(), Offset(seal, y(0.56f)), style = Stroke(2.5.dp.toPx()))
        lock(c.accentText, Offset(seal + paneArea.width / 2, size.height * 0.62f))
    }
}

private fun DrawScope.lock(
    tone: Color,
    centre: Offset,
) {
    val w = 18.dp.toPx()
    val h = 14.dp.toPx()
    val stroke = Stroke(1.75.dp.toPx(), cap = StrokeCap.Round)
    drawRoundRect(tone, Offset(centre.x - w / 2, centre.y), Size(w, h), CornerRadius(3.dp.toPx()), stroke)
    val bow = Size(w * 0.6f, h * 1.1f)
    drawArc(tone, 180f, 180f, useCenter = false, Offset(centre.x - bow.width / 2, centre.y - bow.height / 2), bow, style = stroke)
    drawCircle(tone, 1.5.dp.toPx(), Offset(centre.x, centre.y + h / 2))
}

/** Candle borders of the picture: each candle runs from one value to the next. */
private val PICTURE = listOf(0.26f, 0.2f, 0.32f, 0.25f, 0.38f, 0.32f, 0.47f, 0.4f, 0.54f, 0.48f, 0.6f, 0.55f, 0.66f, 0.7f, 0.74f)
private const val SEAL_FROM = 0.64f
private const val MIN_SHARE = 0.22f
private const val LABEL_SHARE = 0.38f
private val DOT = 3.5.dp
private val LADDER_MIN = 36.dp
private val LADDER_MAX = 120.dp
private val LADDER_TEXT = 20.dp
