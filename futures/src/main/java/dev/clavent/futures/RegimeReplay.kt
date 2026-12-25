package dev.clavent.futures

/** Descriptive chart study only. No account data, order placement or rule updates. */
class RegimeReplay private constructor(val trend: Trend, val bars: Int, private val windows: List<Window>) {
    private data class Window(val entry: Double, val delayed: Double, val exit: Double)

    val returns = windows.map { (it.exit / it.entry - 1.0) * 100.0 }
    val positive: Int get() = returns.count { it > 0.0 }

    data class Scenario(
        val average: Double,
        val delayedAverage: Double,
        val positive: Int,
        val erased: Int,
    )

    /** Equal notional per window. Waiting one bar does not move the exit or select different matches. */
    fun scenario(
        side: Side,
        feeRoundTrip: Double,
    ): Scenario? {
        if (windows.size < MIN_WINDOWS || !feeRoundTrip.isFinite() || feeRoundTrip < 0.0) return null

        fun net(
            entry: Double,
            exit: Double,
        ) = PaperEngine.simulate(entry, exit, 1.0, side, feeRoundTrip).pnl / entry * 100.0
        val immediate = windows.map { net(it.entry, it.exit) }
        val delayed = windows.map { net(it.delayed, it.exit) }
        if (!immediate.average().isFinite() || !delayed.average().isFinite()) return null
        val direction = if (side == Side.LONG) 1 else -1
        return Scenario(
            immediate.average(),
            delayed.average(),
            immediate.count { it > 0.0 },
            returns.indices.count { returns[it] * direction > 0 && immediate[it] <= 0 },
        )
    }

    companion object {
        const val MIN_WINDOWS = 5
        private const val WARMUP = 22
        private const val HORIZON = 4

        /** Match the EMA20 regime, enter on next open, exit four bars later. No overlapping windows. */
        fun study(
            candles: List<Candle>,
            timeframe: Timeframe,
            now: Long,
        ): RegimeReplay? {
            val closed = candles.filter { it.openTime <= now - timeframe.millis }
            if (closed.size < WARMUP || closed.last().openTime <= now - 2 * timeframe.millis) return null
            if (closed.any { !it.open.isFinite() || !it.close.isFinite() || it.open <= 0 || it.close <= 0 }) return null
            if (closed.zipWithNext().any { (a, b) -> b.openTime - a.openTime != timeframe.millis }) return null
            val ema = Indicators.ema(closed.map { it.close }, 20)

            fun trend(i: Int) = trendAt(closed, ema, i)
            val regime = trend(closed.lastIndex)
            val moves = mutableListOf<Window>()
            var i = WARMUP - 1
            while (i + HORIZON < closed.size) {
                if (trend(i) != regime) {
                    i++
                    continue
                }
                val window = Window(closed[i + 1].open, closed[i + 2].open, closed[i + HORIZON].close)
                if (!((window.exit / window.entry - 1.0) * 100.0).isFinite()) return null
                moves += window
                i += HORIZON
            }
            return RegimeReplay(regime, closed.size, moves)
        }

        /** The close's side of EMA20 and the average's slope over two bars; FLAT when they disagree. Needs [i] ≥ 21. */
        internal fun trendAt(
            closed: List<Candle>,
            ema: List<Double?>,
            i: Int,
        ): Trend {
            val current = requireNotNull(ema[i])
            val delta = current - requireNotNull(ema[i - 2])
            return when {
                delta > current * 1e-6 && closed[i].close > current -> Trend.UP
                delta < -current * 1e-6 && closed[i].close < current -> Trend.DOWN
                else -> Trend.FLAT
            }
        }
    }
}
