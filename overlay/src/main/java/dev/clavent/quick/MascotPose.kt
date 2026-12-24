package dev.clavent.quick

import kotlin.math.PI
import kotlin.math.sin

enum class Badge { NONE, ALERT, CHECK }

/** What the Clavent mascot shows (spec 2026-11-27-orion-bubble-design §4.1). Extracted from BubbleLogic.kt (G2/A1). */
enum class BubbleMood { IDLE, WORKING, WAITING, DONE, LISTENING }

/**
 * One frame of the Clavent mascot, in the 100×100 drawing space.
 * [bob] vertical offset, [armSwing] 0..1 arm amplitude, [ringAngle] progress ring head in degrees (null = no ring),
 * [pulse] body scale, [waves] sound ring radii 0..1, [badge] the top-right mark.
 */
data class MascotPose(
    val bob: Float,
    val armSwing: Float,
    val ringAngle: Float?,
    val pulse: Float,
    val eyesClosed: Boolean,
    val waves: List<Float>,
    val badge: Badge,
)

private fun wave(
    tMs: Long,
    periodMs: Long,
): Float = sin(2 * PI * (tMs % periodMs) / periodMs).toFloat()

/** Pose rules from the plan (2026-11-27-orion-bubble Task 2); [reduceMotion] freezes motion but keeps badges. */
fun mascotPose(
    mood: BubbleMood,
    tMs: Long,
    reduceMotion: Boolean,
): MascotPose {
    val t = if (reduceMotion) 0L else tMs
    val pose =
        when (mood) {
            BubbleMood.IDLE -> MascotPose(2 * wave(t, 3000), 0.15f, null, 1f, t % 4000 < 150, emptyList(), Badge.NONE)
            BubbleMood.WORKING -> MascotPose(wave(t, 1200), 1f, (t % 1600) / 1600f * 360f, 1f, false, emptyList(), Badge.NONE)
            BubbleMood.WAITING -> MascotPose(0f, 0.15f, null, 1f + 0.06f * wave(t, 900), false, emptyList(), Badge.ALERT)
            BubbleMood.DONE -> MascotPose(0f, 0.15f, null, 1f, false, emptyList(), Badge.CHECK)
            BubbleMood.LISTENING ->
                MascotPose(0f, 0f, null, 1f, false, (0..2).map { k -> ((t / 1000f) + k / 3f) % 1f }, Badge.NONE)
        }
    if (!reduceMotion) return pose
    return pose.copy(
        bob = 0f,
        ringAngle = null,
        pulse = 1f,
        eyesClosed = false,
        waves = if (mood == BubbleMood.LISTENING) listOf(0.5f) else emptyList(),
    )
}
