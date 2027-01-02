package dev.clavent.brain

/** The chart arithmetic in Blood (native/beyin/grafik). Each call is null or false where the library is missing or broke. */
@Suppress("LongParameterList", "ComplexCondition") // The shape of the C calls.
object ChartGeometry {
    private external fun project(
        value: Double,
        origin: Double,
        span: Double,
        first: Double,
        last: Double,
        clip: Boolean,
    ): Double

    private external fun indicator(
        kind: Int,
        input: DoubleArray,
        a: Int,
        b: Int,
        c: Int,
        out: DoubleArray,
    ): Boolean

    private external fun window(
        first: Double,
        count: Double,
        total: Double,
        pan: Double,
        zoom: Double,
        focus: Double,
        width: Double,
        out: DoubleArray,
    ): Boolean

    private external fun scene(
        input: DoubleArray,
        out: DoubleArray,
    ): Int

    val nativeReady: Boolean by lazy {
        BrainNative.available &&
            try {
                project(1.0, 0.0, 2.0, 0.0, 10.0, false) == 5.0 && window(0.0, 1.0, 1.0, 0.0, 1.0, 0.0, 1.0, DoubleArray(2))
            } catch (_: UnsatisfiedLinkError) {
                false
            }
    }

    fun axis(
        value: Number,
        span: Number,
        last: Float,
        first: Float = 0f,
        origin: Number = 0,
        clip: Boolean = false,
    ): Float {
        val v = value.toDouble()
        val start = origin.toDouble()
        val length = span.toDouble()
        if (nativeReady) return project(v, start, length, first.toDouble(), last.toDouble(), clip).toFloat()
        val t = if (length == 0.0) 0.5 else (v - start) / length
        return (first + (last.toDouble() - first) * if (clip) t.coerceIn(0.0, 1.0) else t).toFloat()
    }

    enum class Indicator(internal val kind: Int) { EMA(1), RSI(2), MACD(3), ATR(4) }

    /** The warm-up is NaN. MACD gives line, signal and difference per value; ATR takes high, low and close per candle. */
    fun indicator(
        which: Indicator,
        input: DoubleArray,
        a: Int,
        b: Int = 0,
        c: Int = 0,
    ): DoubleArray? {
        if (!nativeReady || a < 1 || b < 0 || c < 0) return null
        val size =
            when (which) {
                Indicator.MACD -> input.size * 3
                Indicator.ATR -> input.size / 3
                else -> input.size
            }
        val out = DoubleArray(size)
        return out.takeIf { indicator(which.kind, input, a, b, c, it) }
    }

    /** First visible bar and how many are visible after a pan and a pinch; the bar under the fingers stays there. */
    fun window(
        first: Double,
        count: Double,
        total: Int,
        pan: Float,
        zoom: Float,
        focus: Float,
        width: Float,
    ): Pair<Double, Double>? {
        val out = DoubleArray(2)
        if (!nativeReady || !window(first, count, total.toDouble(), pan.toDouble(), zoom.toDouble(), focus.toDouble(), width.toDouble(), out)) return null
        return out[0] to out[1]
    }

    /** What to paint for the input described in sahne.blood. */
    fun scene(input: DoubleArray): ChartScene? {
        if (!nativeReady) return null
        var room = FIRST_ROOM
        while (room <= MAX_ROOM) {
            val out = DoubleArray(room)
            val n = scene(input, out)
            if (n == 0) return null
            if (n > 0) return ChartScene(out, n)
            room *= 4
        }
        return null
    }

    private const val FIRST_ROOM = 16_384
    private const val MAX_ROOM = 1 shl 22
}

/** A painted list: a head of six numbers, then six per shape. The codes are those of sahne.blood. */
class ChartScene internal constructor(private val cells: DoubleArray, private val used: Int) {
    val bar: Int get() = cells[0].toInt()
    val rsi: Double? get() = cells[1].takeUnless { it.isNaN() }
    val macd: Double? get() = cells[2].takeUnless { it.isNaN() }
    val decimals: Int get() = cells[3].toInt()
    val rsiTop: Float get() = cells[4].toFloat()
    val macdTop: Float get() = cells[5].toFloat()
    val size: Int get() = (used - HEAD) / CELL

    fun kind(i: Int) = cells[HEAD + i * CELL].toInt()

    /** x1, y1, x2, y2 as 0..3. For text, 2 is the value and 3 its decimals or the index of its name. */
    fun at(
        i: Int,
        part: Int,
    ) = cells[HEAD + i * CELL + 1 + part]

    fun tint(i: Int) = cells[HEAD + i * CELL + CELL - 1].toInt()

    companion object {
        private const val HEAD = 6
        private const val CELL = 6
        const val LINE = 1
        const val BOX = 2
        const val NUMBER = 3
        const val TIME = 4
        const val NAME = 5
        const val DASHED = 6
        const val DOTTED = 7
        const val TAG = 8
        const val GRID = 0
        const val TEXT = 1
        const val UP = 2
        const val DOWN = 3
        const val ACCENT = 4
        const val DRAWN = 5
        const val CURSOR = 6
    }
}
