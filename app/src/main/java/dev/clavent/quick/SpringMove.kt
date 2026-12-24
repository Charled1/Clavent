package dev.clavent.quick

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.view.animation.LinearInterpolator
import androidx.compose.animation.core.FloatSpringSpec

/** How a movement of the bubble gives: [bounce] 1 stops dead, below it swings over; [stiff] how fast it gets there. */
internal enum class Give(val bounce: Float, val stiff: Float) {
    PRESS(0.75f, 900f),
    RELEASE(0.45f, 500f),
    SNAP(0.72f, 320f),
    TUCK(1f, 220f),
}

/**
 * A spring from [from] to [to] that keeps the finger's [speed] (px/s). It ends by itself, and with the system's
 * animations off it is at its end at once.
 */
internal fun springMove(
    from: Float,
    to: Float,
    give: Give,
    speed: Float = 0f,
    onEnd: () -> Unit = {},
    onMove: (Float) -> Unit,
): ValueAnimator {
    val spring = FloatSpringSpec(give.bounce, give.stiff, 0.5f)
    val nanos = spring.getDurationNanos(from, to, speed)
    return ValueAnimator.ofFloat(0f, 1f).apply {
        duration = (nanos / NANOS_PER_MS).coerceIn(1L, LONGEST_MS)
        interpolator = LinearInterpolator()
        addUpdateListener {
            val share = it.animatedFraction
            onMove(if (share >= 1f) to else spring.getValueFromNanos((share * nanos).toLong(), from, to, speed))
        }
        addListener(
            object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) = onEnd()
            },
        )
        start()
    }
}

/** Where a thrown bubble would come to rest, so a short flick reaches the other edge. */
internal fun thrownTo(
    at: Float,
    speed: Float,
): Float = at + speed * THROW_S

private const val THROW_S = 0.12f
private const val NANOS_PER_MS = 1_000_000L
private const val LONGEST_MS = 1_500L
