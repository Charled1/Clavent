package dev.clavent.quick

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.os.SystemClock
import android.view.View
import android.view.animation.PathInterpolator
import androidx.annotation.StringRes
import androidx.compose.ui.graphics.toArgb
import dev.clavent.R
import dev.clavent.brain.Motion
import dev.clavent.ui.theme.LivePalette
import kotlin.math.abs

/**
 * The bubble: the winged phone of the app icon on a night disc, its wings reaching over the ring so that it stays a face at real
 * size. Everything is drawn in the draw phase from [facePose]; a state that stands still asks for no further frame.
 */
class ClaventMascotView(context: Context) : View(context) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val line =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val path = Path()
    private val easing = PathInterpolator(0.3f, 0f, 0.1f, 1f)
    private var changed = 0L
    private var from = restingPose(BubbleMood.IDLE)
    private var last = from
    private var screenOn = true

    /** Share of the task's own steps that are done; null while no count is known, then the ring only turns. */
    var progress: Float? = null
        set(value) {
            if (field == value) return
            field = value
            invalidate()
        }

    var mood = BubbleMood.IDLE
        set(value) {
            if (field == value) return
            field = value
            from = last
            looked = false
            changed = SystemClock.uptimeMillis()
            contentDescription = context.getString(moodLabel(value))
            invalidate()
        }

    private var lookX = 0f
    private var lookY = 0f
    private var looked = false

    /** Turns the eyes that way, with a blink ([x] and [y] are -1..1); 0, 0 looks straight ahead. */
    fun lookAt(
        x: Float,
        y: Float,
    ) {
        if (x == lookX && y == lookY) return
        lookX = x
        lookY = y
        from = last
        looked = true
        changed = SystemClock.uptimeMillis()
        invalidate()
    }

    init {
        contentDescription = context.getString(moodLabel(mood))
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (isVisible) invalidate()
    }

    override fun onScreenStateChanged(screenState: Int) {
        super.onScreenStateChanged(screenState)
        screenOn = screenState != SCREEN_STATE_OFF
        if (screenOn) invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val moves = animating(isAttachedToWindow, isShown && screenOn, !ValueAnimator.areAnimatorsEnabled())
        val ms = SystemClock.uptimeMillis() - changed
        draw(canvas, if (moves) ms else null)
        when {
            !moves -> Unit
            ms < FACE_ONCE_MS -> postInvalidateOnAnimation()
            mood.loops -> postInvalidateDelayed(LOOP_FRAME_MS)
        }
    }

    /** Draws the face as a part of somebody else's picture, [side] pixels wide; they say when the next frame is due. */
    fun paint(
        canvas: Canvas,
        side: Int,
        still: Boolean,
    ) {
        if (width != side || height != side) layout(0, 0, side, side)
        draw(canvas, if (still) null else SystemClock.uptimeMillis() - changed)
    }

    /** The face [ms] after the state began; null: the still picture. */
    internal fun draw(
        canvas: Canvas,
        ms: Long?,
    ) {
        val share = if (ms == null) 1f else easing.getInterpolation((ms / TRANSITION_MS).coerceAtMost(1f))
        val glided = between(from, looking(if (ms == null) restingPose(mood) else facePose(mood, ms)), share)
        last = glided
        val pose = if (looked && share < 1f) glided.copy(eye = glided.eye * abs(1f - 2f * share)) else glided
        val scale = minOf(width, height) / SIZE
        canvas.save()
        canvas.translate(width / 2f, height / 2f)
        canvas.scale(scale, scale)
        disc(canvas)
        ring(canvas, pose, (ms ?: 0L) / 1000f, share)
        canvas.translate(0f, pose.lift)
        canvas.rotate(pose.tilt)
        wing(canvas, pose.open, -1f)
        wing(canvas, pose.open + pose.oneWing, 1f)
        head(canvas)
        if (pose.voice > 0f) voice(canvas, pose.voice, (ms ?: 0L) / 1000f)
        eyes(canvas, pose)
        canvas.restore()
    }

    private fun looking(pose: FacePose): FacePose = if (lookX == 0f && lookY == 0f) pose else pose.copy(gazeX = LOOK_X * lookX, gazeY = LOOK_Y * lookY, tilt = pose.tilt + LOOK_TILT * lookX)

    private fun disc(canvas: Canvas) {
        fill.color = SHADOW
        canvas.drawCircle(0f, 0f, DISC + 0.9f, fill)
        fill.color = NIGHT
        canvas.drawCircle(0f, 0f, DISC, fill)
        arc(canvas, RIM, 1f, 0f, FULL)
    }

    private fun arc(
        canvas: Canvas,
        colour: Int,
        width: Float,
        start: Float,
        sweep: Float,
    ) {
        line.color = colour
        line.strokeWidth = width
        canvas.drawArc(-RING, -RING, RING, RING, start, sweep, false, line)
    }

    private fun ring(
        canvas: Canvas,
        pose: FacePose,
        t: Float,
        share: Float,
    ) {
        fun faded(colour: Int) = (colour and 0xFFFFFF) or ((share * 255).toInt() shl 24)
        when (pose.ring) {
            FaceRing.NONE -> Unit
            FaceRing.MOTE ->
                repeat(MOTES) { i ->
                    val a = t / 3.6f * 2 * Math.PI - i * 0.13
                    fill.color = MINT
                    fill.alpha = (share * 255 * (1f - i / MOTES.toFloat())).toInt()
                    canvas.drawCircle(RING * Motion.swing(a), RING * Motion.wave(a), 1.7f - i * 0.12f, fill)
                }
            FaceRing.WORK -> {
                val known = progress
                if (known != null) {
                    arc(
                        canvas,
                        faded(IRIS),
                        RING_WIDTH,
                        TOP,
                        FULL * known,
                    )
                } else {
                    arc(canvas, faded(IRIS), RING_WIDTH, t / 2.8f * FULL % FULL, 86f)
                }
            }
            FaceRing.WAITING -> arc(canvas, faded(AMBER), RING_WIDTH + 0.2f, 0f, FULL)
            FaceRing.CLOSING -> arc(canvas, faded(MINT), RING_WIDTH, TOP, FULL * pose.sweep)
            FaceRing.BROKEN -> repeat(3) { arc(canvas, faded(RED), RING_WIDTH, TOP + 20f + it * 120f, 80f) }
        }
    }

    /** Not the loudness: a drawn pattern that only says that it listens. */
    private fun voice(
        canvas: Canvas,
        height: Float,
        t: Float,
    ) {
        line.color = MINT
        line.strokeWidth = 2f
        for (i in -3..3) {
            val h = height * (1.1f + (3.4f - abs(i) * 0.75f) * (0.5f + 0.5f * Motion.wave(t / 1.1 * 2 * Math.PI + i * 1.9)))
            canvas.drawLine(i * 3.3f, 13f - h, i * 3.3f, 13f + h, line)
        }
    }

    /** The two feathers of the mark, turned up from the shoulder as it opens. */
    private fun wing(
        canvas: Canvas,
        open: Float,
        side: Float,
    ) {
        canvas.save()
        canvas.scale(side * FACE, FACE)
        canvas.rotate(-TURN * open, 14f, 2f)
        path.reset()
        path.moveTo(14f, -17f)
        path.cubicTo(24f, -14f, 34f, -16f, 41.5f, -23f)
        path.cubicTo(41.5f, -8f, 32f, 1.5f, 14f, 2f)
        path.close()
        path.moveTo(14f, -2f)
        path.cubicTo(22f, 2.5f, 29f, 2.5f, 35.5f, -0.5f)
        path.cubicTo(33f, 10f, 25f, 15.5f, 14f, 14.5f)
        path.close()
        line.color = OUTLINE
        line.strokeWidth = 3.2f
        canvas.drawPath(path, line)
        fill.color = WING
        canvas.drawPath(path, fill)
        canvas.restore()
    }

    /** The phone: a dark face in a bone frame, flat on purpose. */
    private fun head(canvas: Canvas) {
        canvas.scale(FACE, FACE)
        fill.color = OUTLINE
        canvas.drawRoundRect(-22.4f, -30.4f, 22.4f, 30.4f, 17.4f, 17.4f, fill)
        fill.color = WING
        canvas.drawRoundRect(-21f, -29f, 21f, 29f, 16f, 16f, fill)
        fill.color = OUTLINE
        canvas.drawRoundRect(-17.6f, -25.6f, 17.6f, 25.6f, 12.6f, 12.6f, fill)
    }

    private fun eyes(
        canvas: Canvas,
        pose: FacePose,
    ) {
        canvas.translate(pose.gazeX, pose.gazeY - 6f)
        fill.color = MINT
        line.color = MINT
        line.strokeWidth = 4f
        val lid = pose.eye.coerceIn(0f, 1f)
        for (side in intArrayOf(-1, 1)) {
            val x = side * 7f
            when (pose.eyes) {
                FaceEyes.OPEN -> {
                    val w = 5.8f * pose.wide / 2
                    val h = maxOf(3f, 12.6f * pose.eye) / 2
                    canvas.drawRoundRect(x - w, -h, x + w, h, w, w, fill)
                }
                FaceEyes.SMILE -> {
                    path.reset()
                    path.moveTo(x - 4.2f, 2.2f)
                    path.quadTo(x, 2.2f - 8.4f * lid, x + 4.2f, 2.2f)
                    canvas.drawPath(path, line)
                }
                FaceEyes.FLAT -> canvas.drawLine(x - 3.6f, -1.1f * side, x + 3.6f, 1.1f * side, line)
            }
        }
    }

    companion object {
        private const val SIZE = 68f
        private const val DISC = 26f
        private const val RING = 24.6f
        private const val RING_WIDTH = 2.4f
        private const val FACE = 0.744f
        private const val LOOK_X = 4.6f
        private const val LOOK_Y = 3.6f
        private const val LOOK_TILT = 5f
        private const val MOTES = 9
        private const val FULL = 360f
        private const val TOP = -90f
        private const val TRANSITION_MS = 420f

        /** Slow loops look the same at 30 frames; only changes of state run at the screen's own rate. */
        private const val LOOP_FRAME_MS = 32L
        private const val SHADOW = 0x590B0A12
        private const val RIM = 0x2EF0EBFF
        private const val OUTLINE = 0xFF11152A.toInt()
        private const val NIGHT = 0xFF262D4A.toInt()
        private const val WING = 0xFFD3CDBF.toInt()

        /** How far the wings turn up when they are fully open. */
        private const val TURN = 14f
        private const val AMBER = 0xFFE6CF86.toInt()
        private const val RED = 0xFFD98573.toInt()
        private val MINT = LivePalette.mint.toArgb()
        private val IRIS = LivePalette.iris.toArgb()

        internal fun animating(
            attached: Boolean,
            visible: Boolean,
            reduceMotion: Boolean,
        ): Boolean = attached && visible && !reduceMotion
    }
}

@StringRes
fun moodLabel(mood: BubbleMood): Int =
    when (mood) {
        BubbleMood.IDLE -> R.string.bubble_mood_idle
        BubbleMood.LISTENING -> R.string.bubble_mood_listening
        BubbleMood.THINKING -> R.string.bubble_mood_thinking
        BubbleMood.WORKING -> R.string.bubble_mood_working
        BubbleMood.WAITING -> R.string.bubble_mood_waiting
        BubbleMood.DONE -> R.string.bubble_mood_done
        BubbleMood.FAILED -> R.string.bubble_mood_failed
    }
