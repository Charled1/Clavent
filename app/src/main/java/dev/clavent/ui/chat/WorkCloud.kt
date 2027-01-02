package dev.clavent.ui.chat

import android.animation.ValueAnimator
import android.graphics.Paint
import androidx.compose.animation.core.withInfiniteAnimationFrameMillis
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.clavent.brain.Motion
import dev.clavent.ui.theme.Cp
import kotlinx.coroutines.delay

/**
 * What the agent does, as dots that take a form: a ball while it thinks, rings while it searches, a phone while it touches
 * one. It moves only while there is work and stands still when the phone's animations are off.
 * Every frame redraws the window, so it is quick only while it changes its form; its own motion is slow and needs few frames.
 * The sentence beside it says the same, so a screen reader hears nothing from the picture.
 */
@Composable
internal fun WorkCloud(
    shape: WorkShape,
    modifier: Modifier = Modifier,
    size: Dp = 40.dp,
) {
    val c = Cp.colors
    val dots = remember { CloudDots(shape) }
    var clock by remember { mutableLongStateOf(0L) }
    LaunchedEffect(Unit) {
        if (!ValueAnimator.areAnimatorsEnabled()) return@LaunchedEffect
        var first = -1L
        while (true) {
            withInfiniteAnimationFrameMillis {
                if (first < 0) first = it
                clock = it - first
            }
            delay(if (dots.changing(clock)) QUICK_MS else SLOW_MS)
        }
    }
    val color = if (shape == WorkShape.WAIT) c.warn else c.accent
    Canvas(modifier.size(size).graphicsLayer()) { with(dots) { draw(shape, clock, color) } }
}

/** The dots between two forms, and the room they are drawn from; made once and used for every frame. */
private class CloudDots(private var now: WorkShape) {
    private var before = now
    private var changed = -MORPH_MS
    private val asked = DoubleArray(4)
    private val dots = DoubleArray(CLOUD_DOTS * PARTS)
    private val points = Array(LIGHTS) { FloatArray(CLOUD_DOTS * 2) }
    private val counts = IntArray(LIGHTS)
    private val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            strokeCap = Paint.Cap.ROUND
            style = Paint.Style.STROKE
        }

    fun changing(clock: Long) = clock - changed < MORPH_MS

    fun DrawScope.draw(
        shape: WorkShape,
        clock: Long,
        color: Color,
    ) {
        if (shape != now) {
            before = now
            now = shape
            // At rest there is no clock to finish the change with.
            changed = if (clock == 0L) -MORPH_MS else clock
        }
        asked[0] = now.ordinal.toDouble()
        asked[1] = before.ordinal.toDouble()
        asked[2] = (clock - changed) / MORPH_MS.toDouble()
        asked[3] = START + clock / SECOND
        if (!Motion.draw(Motion.Picture.CLOUD, asked, dots)) return
        counts.fill(0)
        repeat(CLOUD_DOTS) { i ->
            val light = (dots[i * PARTS + 2] * LIGHTS).toInt().coerceIn(0, LIGHTS - 1)
            val at = counts[light]
            points[light][at] = center.x + dots[i * PARTS].toFloat() * size.width * REACH
            points[light][at + 1] = center.y + dots[i * PARTS + 1].toFloat() * size.height * REACH
            counts[light] = at + 2
        }
        drawIntoCanvas { canvas ->
            repeat(LIGHTS) { light ->
                paint.color = color.copy(alpha = FAINT + (1 - FAINT) * light / (LIGHTS - 1)).toArgb()
                paint.strokeWidth = size.width * (THIN + THICKER * light)
                canvas.nativeCanvas.drawPoints(points[light], 0, counts[light], paint)
            }
        }
    }
}

private const val PARTS = 3
private const val LIGHTS = 4
private const val MORPH_MS = 600L
private const val QUICK_MS = 24L
private const val SLOW_MS = 60L
private const val SECOND = 1000.0

/** A moment at which every form is easy to know, for the picture that stands still. */
private const val START = 1.2
private const val REACH = 0.46f
private const val FAINT = 0.28f
private const val THIN = 0.036f
private const val THICKER = 0.006f
