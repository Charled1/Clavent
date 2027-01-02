package dev.clavent.futures

import dev.clavent.brain.ChartGeometry
import dev.clavent.brain.ChartGeometry.Indicator

data class Macd(val macd: Double, val signal: Double, val hist: Double)

/**
 * The single indicator implementation (spec: the order gate, the scan prefilter, the simulator and `market_data`
 * all read these), worked out in Blood. Every list has the input's length; the warm-up region is `null`.
 */
object Indicators {
    /** EMA seeded with the simple average of the first [period] values. */
    fun ema(
        values: List<Double>,
        period: Int,
    ): List<Double?> = blood(Indicator.EMA, values.toDoubleArray(), period)?.let(::gaps) ?: IndicatorRules.ema(values, period)

    /** Wilder RSI: the first average is a simple one over [period] changes, then Wilder smoothing. */
    fun rsi(
        closes: List<Double>,
        period: Int = 14,
    ): List<Double?> = blood(Indicator.RSI, closes.toDoubleArray(), period)?.let(::gaps) ?: IndicatorRules.rsi(closes, period)

    fun macd(
        closes: List<Double>,
        fast: Int = 12,
        slow: Int = 26,
        signal: Int = 9,
    ): List<Macd?> {
        val out = blood(Indicator.MACD, closes.toDoubleArray(), fast, slow, signal) ?: return IndicatorRules.macd(closes, fast, slow, signal)
        return closes.indices.map { i -> if (out[i * 3].isNaN()) null else Macd(out[i * 3], out[i * 3 + 1], out[i * 3 + 2]) }
    }

    /** Wilder ATR: true range, first value the simple average of [period] ranges. */
    fun atr(
        candles: List<Candle>,
        period: Int = 14,
    ): List<Double?> {
        val flat = DoubleArray(candles.size * 3)
        candles.forEachIndexed { i, c ->
            flat[i * 3] = c.high
            flat[i * 3 + 1] = c.low
            flat[i * 3 + 2] = c.close
        }
        return blood(Indicator.ATR, flat, period)?.let(::gaps) ?: IndicatorRules.atr(candles, period)
    }

    /** NaN means "warming up" on the way back, so a price that is not a number never goes in. */
    private fun blood(
        which: Indicator,
        input: DoubleArray,
        a: Int,
        b: Int = 0,
        c: Int = 0,
    ): DoubleArray? = if (input.all { it.isFinite() }) ChartGeometry.indicator(which, input, a, b, c) else null

    private fun gaps(values: DoubleArray): List<Double?> = values.map { v -> v.takeUnless { it.isNaN() } }

    /** The extreme 1h wick of the last [hours] candles: the highest high for a short's stop, the lowest low for a long's. */
    fun extremeWick(
        candles: List<Candle>,
        side: Side,
        hours: Int = 12,
    ): Double {
        val last = candles.takeLast(hours)
        require(last.isNotEmpty()) { "no candles" }
        return if (side == Side.SHORT) last.maxOf { it.high } else last.minOf { it.low }
    }

    /**
     * 4h trend: EMA20's slope over its last 3 values and the last close's side of it. Both pointing the same way
     * gives UP or DOWN; anything else (or too little data) is FLAT.
     */
    fun trend4h(h4: List<Candle>): Trend {
        val e = ema(h4.map { it.close }, 20)
        if (h4.size < 22 || e.takeLast(3).any { it == null }) return Trend.FLAT
        val (a, _, c) = e.takeLast(3).map { it!! }
        val close = h4.last().close
        val eps = c * 1e-6
        return when {
            c - a > eps && close > c -> Trend.UP
            a - c > eps && close < c -> Trend.DOWN
            else -> Trend.FLAT
        }
    }
}
