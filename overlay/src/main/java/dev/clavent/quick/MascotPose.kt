package dev.clavent.quick

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** What the bubble's face shows. */
enum class BubbleMood { IDLE, LISTENING, THINKING, WORKING, WAITING, DONE, FAILED }

enum class FaceEyes { OPEN, SMILE, FLAT }

/** The ring around the face; only [WAITING] is amber, only [BROKEN] is red. */
enum class FaceRing { NONE, MOTE, WORK, WAITING, CLOSING, BROKEN }

/**
 * One frame of the Clavent face, in the 68-unit square of the bubble's window
 * (docs/design/leap/maketler-14-balon.html).
 * [open] how far the wings are raised, [oneWing] the right wing's extra lift, [tilt] degrees, [lift] and gaze in units,
 * [eye] and [wide] the size of the open eyes, [voice] the height of the sound lines, [sweep] the closed
 * share of the ring.
 */
data class FacePose(
    val open: Float = 0f,
    val oneWing: Float = 0f,
    val tilt: Float = 0f,
    val lift: Float = 0f,
    val gazeX: Float = 0f,
    val gazeY: Float = 0f,
    val eye: Float = 1f,
    val wide: Float = 1f,
    val voice: Float = 0f,
    val sweep: Float = 0f,
    val eyes: FaceEyes = FaceEyes.OPEN,
    val ring: FaceRing = FaceRing.NONE,
)

private const val TAU = 2 * PI
private const val WORK_BEAT_S = 3.2f

/** Share of a work beat the wings take; the rest is a glide. */
private const val BEAT_SHARE = 0.34f

/** Swings of a shake before it has died out. */
private const val SHAKES = 1.5

/** A state that is entered plays once for at most this long; after it the picture stands still. */
const val FACE_ONCE_MS = 900L

/** These go on for as long as they last; every other state is a still picture after [FACE_ONCE_MS]. */
val BubbleMood.loops: Boolean
    get() = this == BubbleMood.LISTENING || this == BubbleMood.THINKING || this == BubbleMood.WORKING

private fun turn(
    t: Float,
    seconds: Float,
): Double = t / seconds * TAU

private fun wave(
    t: Float,
    seconds: Float,
): Float = sin(turn(t, seconds)).toFloat()

/** 0 at the start and the end of the first [seconds], 1 in between. */
private fun arc(
    t: Float,
    seconds: Float,
): Float = if (t >= seconds) 0f else sin(t / seconds * PI).toFloat()

/** A shake that dies out within [seconds]. */
private fun shake(
    t: Float,
    seconds: Float,
): Float = if (t >= seconds) 0f else sin(t / seconds * TAU * SHAKES).toFloat() * (1f - t / seconds)

/** The face [ms] after [mood] began: a table of poses, whose numbers are the drawing itself. */
@Suppress("MagicNumber", "LongMethod")
fun facePose(
    mood: BubbleMood,
    ms: Long,
): FacePose {
    val t = ms.coerceAtLeast(0L) / 1000f
    return when (mood) {
        BubbleMood.IDLE -> FacePose(open = -0.35f, eye = 0.92f)
        BubbleMood.LISTENING ->
            FacePose(
                open = 0.5f + 0.1f * wave(t, 2.4f),
                lift = -3.4f,
                eye = 1.16f,
                wide = 1.14f,
                voice = 1f,
            )
        BubbleMood.THINKING ->
            FacePose(
                open = -0.1f,
                tilt = 3f * wave(t, 4.2f),
                gazeX = 2.1f * wave(t, 4.2f),
                gazeY = -2.3f + 0.4f * cos(turn(t, 2.1f)).toFloat(),
                eye = 0.9f,
                ring = FaceRing.MOTE,
            )
        BubbleMood.WORKING -> {
            val c = t % WORK_BEAT_S / WORK_BEAT_S
            val beat = if (c < BEAT_SHARE) (sin(c / BEAT_SHARE * TAU) * sin(c / BEAT_SHARE * PI)).toFloat() else 0f
            FacePose(
                open = 0.35f + 0.5f * beat,
                lift = -beat,
                gazeX = 1.7f * wave(t, 1.6f),
                gazeY = 1.5f,
                eye = 0.82f,
                ring = FaceRing.WORK,
            )
        }
        BubbleMood.WAITING ->
            FacePose(
                open = 0.1f,
                oneWing = 1f + 0.35f * shake(t, 0.9f),
                tilt = -5f,
                gazeX = -1.6f,
                eye = 1.08f,
                ring = FaceRing.WAITING,
            )
        BubbleMood.DONE ->
            FacePose(
                open = 0.95f + 0.5f * arc(t, 0.7f),
                lift = -2.6f * arc(t, 0.7f),
                sweep = (t / 0.6f).coerceAtMost(1f),
                eyes = FaceEyes.SMILE,
                ring = FaceRing.CLOSING,
            )
        BubbleMood.FAILED ->
            FacePose(
                open = -0.8f,
                lift = 0.8f,
                gazeX = 1.6f * shake(t, 0.7f),
                gazeY = 0.8f,
                eyes = FaceEyes.FLAT,
                ring = FaceRing.BROKEN,
            )
    }
}

private const val HALF = 0.5f

/** The picture a state rests in; with the system's animations off it is the only one. */
fun restingPose(mood: BubbleMood): FacePose = facePose(mood, if (mood.loops) 0L else FACE_ONCE_MS)

/** Between two states: everything glides, and the eyes blink once when they change their shape. */
fun between(
    from: FacePose,
    to: FacePose,
    share: Float,
): FacePose {
    if (share >= 1f) return to

    fun mix(part: (FacePose) -> Float) = part(from) + (part(to) - part(from)) * share
    val late = share >= HALF
    val lid = if (from.eyes == to.eyes) 1f else abs(1f - share / HALF)
    return FacePose(
        open = mix { it.open },
        oneWing = mix { it.oneWing },
        tilt = mix { it.tilt },
        lift = mix { it.lift },
        gazeX = mix { it.gazeX },
        gazeY = mix { it.gazeY },
        eye = mix { it.eye } * lid,
        wide = mix { it.wide },
        voice = mix { it.voice },
        sweep = to.sweep,
        eyes = if (late) to.eyes else from.eyes,
        ring = to.ring,
    )
}
