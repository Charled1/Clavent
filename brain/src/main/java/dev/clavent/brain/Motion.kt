package dev.clavent.brain

/**
 * The arithmetic of what moves, in Blood (native/beyin/grafik/hareket.blood): the dot cloud, the universe around the face
 * and the single-number curves. Without the library every curve stands at its end, so a picture is still and complete.
 */
object Motion {
    private external fun curve(
        kind: Int,
        x: Double,
        y: Double,
    ): Double

    private external fun places(
        kind: Int,
        input: DoubleArray,
        out: DoubleArray,
    ): Boolean

    val nativeReady: Boolean by lazy {
        BrainNative.available &&
            try {
                curve(SWING, 0.0, 0.0) == 1.0
            } catch (_: UnsatisfiedLinkError) {
                false
            }
    }

    /** One number at [x], usually milliseconds; [rest] is where it stands without the library. */
    enum class Curve(internal val kind: Int, internal val rest: Float) {
        /** How far a thrown light has come. */
        FLIGHT(3, 1f),

        /** How far star y has come out of the middle. */
        BIRTH(4, 1f),
        HOP(5, 0f),

        /** How far a bow stands off the straight line at share x of the way. */
        BOW(6, 0f),

        /** The share of the way to its target a thing goes in a frame of x. */
        APPROACH(7, 1f),
        WAKING_EYES(8, 1f),
        WAKING_LIGHT(9, 1f),
        WAKING_DAY(10, 1f),
        WAKING_FLAP(11, 0f),
        WAKING_WORDS(12, 1f),
    }

    fun of(
        which: Curve,
        x: Number,
        y: Number = 0,
    ): Float = if (nativeReady) curve(which.kind, x.toDouble(), y.toDouble()).toFloat() else which.rest

    /** The sine of [x] radians. */
    fun wave(x: Number): Float = if (nativeReady) curve(WAVE, x.toDouble(), 0.0).toFloat() else 0f

    /** The cosine of [x] radians. */
    fun swing(x: Number): Float = if (nativeReady) curve(SWING, x.toDouble(), 0.0).toFloat() else 1f

    /** Lists of places; what goes in and comes out stands beside each function in hareket.blood. */
    enum class Picture(internal val kind: Int) { CLOUD(1), APPS(2), RING(3), DUST(4), NAME_OVER(5), TOUCH(6), THREAD(7) }

    /** Fills [out]; false where the library is missing or refuses the input, and [out] is then as it was. */
    fun draw(
        which: Picture,
        input: DoubleArray,
        out: DoubleArray,
    ): Boolean = nativeReady && places(which.kind, input, out)

    private const val WAVE = 1
    private const val SWING = 2
}
