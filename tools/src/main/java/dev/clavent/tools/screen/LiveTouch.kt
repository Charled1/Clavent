package dev.clavent.tools.screen

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Point
import android.os.SystemClock
import android.view.View
import dev.clavent.tools.R
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

/** Ephemeral feedback only. No app names, screenshots or input text cross this boundary. */
data class LiveTouch(val display: Int, val x: Float, val y: Float, val time: Long) {
    companion object {
        const val DURATION = 840L

        fun fromPixels(
            display: Int,
            x: Int,
            y: Int,
            width: Int,
            height: Int,
            time: Long,
        ): LiveTouch? {
            if (display < 0 || x !in 0 until width || y !in 0 until height) return null
            return LiveTouch(display, x.toFloat() / width, y.toFloat() / height, time)
        }
    }

    fun visibleOn(
        id: Int?,
        now: Long,
    ): Boolean = id == display && now - time in 0 until DURATION
}

object LiveTouches {
    private val events = MutableSharedFlow<LiveTouch>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val taps = events.asSharedFlow()

    /** Displays whose content just changed; only the display id, nothing of what is on it. */
    private val changed = MutableSharedFlow<Int>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val changes = changed.asSharedFlow()

    internal fun publish(touch: LiveTouch) {
        events.tryEmit(touch)
    }

    internal fun change(display: Int) {
        changed.tryEmit(display)
    }
}

/** Draw on the existing non-interactive border. It is removed during screen capture. */
internal class LiveBorder(context: Context) : View(context) {
    private var touch: LiveTouch? = null
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val sprite = context.getDrawable(R.drawable.ic_live)?.mutate()
    private val origin = IntArray(2)
    private val density = resources.displayMetrics.density

    private var targetX = 0
    private var targetY = 0

    /** The live talk's thread: from its strip to the touched place. */
    private val thread = Path()

    /** With a thread the mark stays long enough to be followed with the eye. */
    private fun lasting() = if (LiveDock.anchor.value != null) THREAD_MS else LiveTouch.DURATION

    private fun drawThread(
        canvas: Canvas,
        from: Point,
        x: Float,
        y: Float,
        opacity: Int,
    ) {
        val radius = 22f * density
        val fx = from.x.toFloat() - origin[0]
        val fy = from.y.toFloat() - origin[1]
        val side = if (x > width / 2f) -1f else 1f
        val lane = (x + side * radius * 2.4f).coerceIn(radius, width - radius)
        val middle = y + (fy - y) * 0.55f
        val turn = if (fy > y) 1f else -1f
        thread.rewind()
        thread.moveTo(fx, fy)
        thread.cubicTo(fx, fy - (fy - middle) * 0.6f, lane, middle + (fy - middle) * 0.5f, lane, middle)
        thread.lineTo(lane, y + turn * radius * 1.4f)
        thread.quadTo(lane, y, x + side * radius, y)
        paint.style = Paint.Style.STROKE
        paint.strokeCap = Paint.Cap.ROUND
        paint.strokeWidth = 3f * density
        paint.color = IRIS
        paint.alpha = opacity
        canvas.drawPath(thread, paint)
        canvas.drawCircle(x, y, radius, paint)
    }

    fun mark(
        event: LiveTouch,
        x: Int,
        y: Int,
    ) {
        targetX = x
        targetY = y
        touch = event
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val event = touch ?: return
        val now = SystemClock.elapsedRealtime()
        val age = now - event.time
        if (event.display != 0 || age !in 0 until lasting()) return
        val progress = age.toFloat() / lasting()
        val motion = ValueAnimator.areAnimatorsEnabled()
        val opacity = (255 * (1f - progress * progress)).toInt()
        getLocationOnScreen(origin)
        val x = targetX.toFloat() - origin[0]
        val y = targetY.toFloat() - origin[1]
        LiveDock.anchor.value?.let { from ->
            drawThread(canvas, from, x, y, opacity)
            if (motion) postInvalidateOnAnimation() else postInvalidateDelayed(lasting() - age)
            return
        }
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * density
        paint.color = 0xffa899ff.toInt()
        paint.alpha = opacity
        canvas.drawCircle(x, y, density * (if (motion) 7f + 22f * progress else 12f), paint)
        paint.style = Paint.Style.FILL
        paint.color = 0xff37266b.toInt()
        paint.alpha = opacity
        canvas.drawCircle(x, y, 6f * density, paint)
        paint.color = 0xffa4ffed.toInt()
        paint.alpha = opacity
        canvas.drawCircle(x, y, 3.5f * density, paint)
        if (motion) {
            val side = if (x < width / 2f) 1f else -1f
            val above = if (y > 96f * density) -1f else 1f
            val travel = (1f - progress * 3f).coerceAtLeast(0f)
            val dx = side * density * (26f + 22f * travel * travel)
            val dy = above * density * (28f + 10f * travel + 7f * progress)
            val half = (22f * density).toInt()
            canvas.save()
            canvas.translate(x + dx, y + dy)
            canvas.rotate(-side * (6f + 12f * travel))
            sprite?.apply {
                setBounds(-half, -half, half, half)
                this.alpha = opacity
                draw(canvas)
            }
            canvas.restore()
            postInvalidateOnAnimation()
        } else {
            postInvalidateDelayed(LiveTouch.DURATION - (now - event.time))
        }
    }

    private companion object {
        const val THREAD_MS = 1_600L
        const val IRIS = 0xffa28aff.toInt()
    }
}
