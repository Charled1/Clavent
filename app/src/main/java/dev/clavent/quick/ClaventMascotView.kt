package dev.clavent.quick

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import dev.clavent.ui.chat.drawCompanion
import android.os.SystemClock
import android.view.View
import android.view.animation.PathInterpolator
import dev.clavent.R
import kotlin.math.cos

private const val IDLE_OPEN = 0.68f
private const val LISTEN_OPEN = 0.84f
private const val WAIT_OPEN = 0.88f
private const val APPROVED_OPEN = 1.12f

internal enum class BubbleVisual(val opening: Float, val amber: Boolean = false) {
    IDLE(IDLE_OPEN),
    LISTENING(LISTEN_OPEN),
    WORKING(1f),
    NEEDS_APPROVAL(WAIT_OPEN, amber = true),
    APPROVED(APPROVED_OPEN),
}

internal fun BubbleMood.visual(): BubbleVisual =
    when (this) {
        BubbleMood.IDLE -> BubbleVisual.IDLE
        BubbleMood.LISTENING -> BubbleVisual.LISTENING
        BubbleMood.WORKING -> BubbleVisual.WORKING
        BubbleMood.WAITING -> BubbleVisual.NEEDS_APPROVAL
        BubbleMood.DONE -> BubbleVisual.APPROVED
    }

/** The same Clavent character as Live, inside the floating status ring. */
class ClaventMascotView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wing = Path()
    private val scope = CanvasDrawScope()
    private val density = Density(1f)
    private val easing = PathInterpolator(0.2f, 0f, EASE_X, 1f)
    private val purple = context.getColor(R.color.brand_primary_dark)
    private val amber = context.getColor(R.color.brand_waiting_accent_dark)
    private val surface = context.getColor(R.color.brand_night_card)
    private var changed = 0L
    private var opening = BubbleMood.IDLE.visual().opening
    private var start = opening
    private var target = BubbleMood.IDLE.visual()

    var reduceMotion = false
        set(value) {
            field = value
            invalidate()
        }

    var mood = BubbleMood.IDLE
        set(value) {
            if (field == value) return
            field = value
            target = value.visual()
            start = opening
            changed = SystemClock.uptimeMillis()
            contentDescription = context.getString(moodLabel(value))
            invalidate()
        }

    init {
        contentDescription = context.getString(moodLabel(mood))
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val moving = animating(isAttachedToWindow, isShown, reduceMotion || !ValueAnimator.areAnimatorsEnabled())
        val elapsed = if (moving) SystemClock.uptimeMillis() - changed else 0L
        val fraction = if (moving) (elapsed / TRANSITION).coerceAtMost(1f) else 1f
        opening = start + (target.opening - start) * easing.getInterpolation(fraction)
        val scale = minOf(width, height) / SIZE
        canvas.save()
        canvas.translate((width - SIZE * scale) / 2, (height - SIZE * scale) / 2)
        canvas.scale(scale, scale)
        drawDisc(canvas, elapsed, moving)
        val gesture = bubbleGesture(mood, elapsed, moving)
        canvas.rotate(gesture.tilt, SIZE / 2, SIZE / 2)
        canvas.translate(0f, gesture.lift)
        scope.draw(
            density,
            LayoutDirection.Ltr,
            androidx.compose.ui.graphics.Canvas(canvas),
            androidx.compose.ui.geometry.Size(SIZE, SIZE),
        ) {
            drawCompanion(
                wing, center, 134f + 10f * opening,
                if (moving) (elapsed % 6000L) / 6000f else 0.1f,
                state = if (mood == BubbleMood.LISTENING) dev.clavent.assistant.VoiceOrbState.LISTENING
                    else dev.clavent.assistant.VoiceOrbState.IDLE,
                energy = gesture.energy,
                look = androidx.compose.ui.geometry.Offset(gesture.gaze, 0f),
                thinking = if (mood == BubbleMood.WORKING) 1f else 0f,
                flap = (opening - 0.8f) * 15f + gesture.flap,
            )
        }
        canvas.restore()
        val looping = mood == BubbleMood.WORKING || mood == BubbleMood.LISTENING
        if (moving && (fraction < 1f || looping || gesture.continues)) {
            postInvalidateDelayed(32L)
        }
    }

    private fun drawDisc(
        canvas: Canvas,
        elapsed: Long,
        moving: Boolean,
    ) {
        paint.style = Paint.Style.FILL
        paint.color = surface
        canvas.drawCircle(80f, 80f, RADIUS, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = if (target.amber) ALERT_WIDTH else RING_WIDTH
        paint.color =
            when {
                target.amber -> amber
                mood == BubbleMood.DONE -> purple
                else -> RIM
            }
        canvas.drawCircle(80f, 80f, RADIUS, paint)
        paint.color = purple
        if (mood == BubbleMood.WORKING) {
            paint.strokeCap = Paint.Cap.ROUND
            canvas.drawArc(6f, 6f, ARC_END, ARC_END, elapsed % SPIN * TURN / SPIN - 90f, 90f, false, paint)
        } else if (mood == BubbleMood.LISTENING) {
            paint.strokeWidth = 2f
            val pulse = PULSE_MID - PULSE_RANGE * cos(elapsed * 2 * Math.PI / PULSE)
            paint.alpha = if (moving) pulse.toInt() else STILL_ALPHA
            canvas.drawCircle(80f, 80f, PULSE_RADIUS, paint)
        }
    }

    companion object {
        private const val PULSE_RANGE = 41
        private const val PULSE_MID = 87
        private const val STILL_ALPHA = 115
        private const val IDLE_ALPHA = 204
        private const val RADIUS = 74f
        private const val PULSE_RADIUS = 62f
        private const val ALERT_WIDTH = 4f
        private const val RING_WIDTH = 3f
        private const val ARC_END = 154f
        private const val TURN = 360f
        private const val EASE_X = 0.01f
        private const val SIZE = 160f
        private const val TRANSITION = 400f
        private const val SPIN = 1400L
        private const val PULSE = 1200L
        private const val RIM = 0xFF2E2A45.toInt()

        internal fun animating(
            attached: Boolean,
            visible: Boolean,
            reduceMotion: Boolean,
        ): Boolean = attached && visible && !reduceMotion
    }
}

fun moodLabel(mood: BubbleMood): Int =
    when (mood) {
        BubbleMood.IDLE -> R.string.bubble_mood_idle
        BubbleMood.WORKING -> R.string.bubble_mood_working
        BubbleMood.WAITING -> R.string.bubble_mood_waiting
        BubbleMood.DONE -> R.string.bubble_mood_done
        BubbleMood.LISTENING -> R.string.bubble_mood_listening
    }
