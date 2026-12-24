package dev.clavent.quick

import kotlin.math.PI
import kotlin.math.sin

internal data class BubbleGesture(
    val tilt: Float = 0f,
    val lift: Float = 0f,
    val gaze: Float = 0f,
    val flap: Float = 0f,
    val energy: Float = 0f,
    val continues: Boolean = false,
)

/** Anticipation, wing beat and landing are bounded. Only active listening/working need a continuous clock. */
internal fun bubbleGesture(mood: BubbleMood, elapsed: Long, moving: Boolean): BubbleGesture {
    if (!moving) return BubbleGesture()
    // A quick double wing beat followed by a glide. Reuse the existing working frame clock.
    if (mood == BubbleMood.WORKING) {
        val phase = elapsed.coerceAtLeast(0L) % 3200L / 3200.0
        val glide = sin(phase * 2 * PI).toFloat()
        val stroke = (phase * 2).coerceAtMost(1.0)
        val beat = (sin(stroke * PI) * sin(stroke * 4 * PI)).toFloat()
        return BubbleGesture(
            tilt = 2.5f * glide, lift = -2.5f * glide, gaze = 1.8f * glide, flap = 6f * beat,
        )
    }
    val progress = (elapsed / 840f).coerceIn(0f, 1f)
    if (progress == 1f && mood != BubbleMood.LISTENING) return BubbleGesture()
    val arc = if (progress == 1f) 0f else sin(progress * PI).toFloat()
    val beat = sin(progress * 4 * PI).toFloat()
    return when (mood) {
        BubbleMood.DONE -> BubbleGesture(
            tilt = 6f * arc * beat,
            lift = arc * (4f * beat - 5f),
            flap = 9f * arc * beat,
            continues = progress < 1f,
        )
        BubbleMood.WAITING -> BubbleGesture(
            tilt = -9f * arc, gaze = -3f * arc, flap = -3f * arc, continues = progress < 1f,
        )
        BubbleMood.LISTENING -> BubbleGesture(
            tilt = 4f * arc,
            energy = 0.25f + 0.15f * sin((elapsed % 1600L) * PI / 800).toFloat(),
        )
        else -> BubbleGesture()
    }
}
