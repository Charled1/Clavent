package dev.clavent.futures

import kotlin.math.abs
import kotlin.math.max

data class Macd(val macd: Double, val signal: Double, val hist: Double)

/**
 * The single indicator implementation (spec: the order gate, the scan prefilter, the simulator and `market_data`
 * all read these). Every list has the input's length; the warm-up region is `null`.
 */
object Indicators {
    /** EMA seeded with the simple average of the first [period] values. */
    fun ema(
        values: List<Double>,
        period: Int,
    ): List<Double?> {
        val out = MutableList<Double?>(values.size) { null }
        if (values.size < period) return out
        val k = 2.0 / (period + 1)
        var prev = values.take(period).average()
        out[period - 1] = prev
        for (i in period until values.size) {
            prev = values[i] * k + prev * (1 - k)
            out[i] = prev
        }
        return out
    }

    /** Wilder RSI: the first average is a simple one over [period] changes, then Wilder smoothing. */
    fun rsi(
        closes: List<Double>,
        period: Int = 14,
    ): List<Double?> {
        val out = MutableList<Double?>(closes.size) { null }
        if (closes.size <= period) return out
        var gain = 0.0
        var loss = 0.0
        for (i in 1..period) {
            val d = closes[i] - closes[i - 1]
            if (d > 0) gain += d else loss -= d
        }
        gain /= period
        loss /= period
        out[period] = rsiOf(gain, loss)
        for (i in period + 1 until closes.size) {
            val d = closes[i] - closes[i - 1]
            gain = (gain * (period - 1) + max(d, 0.0)) / period
            loss = (loss * (period - 1) + max(-d, 0.0)) / period
            out[i] = rsiOf(gain, loss)
        }
        return out
    }

    private fun rsiOf(
        gain: Double,
        loss: Double,
    ): Double =
        when {
            loss == 0.0 && gain == 0.0 -> 50.0
            loss == 0.0 -> 100.0
            else -> 100.0 - 100.0 / (1 + gain / loss)
        }

    fun macd(
        closes: List<Double>,
        fast: Int = 12,
        slow: Int = 26,
        signal: Int = 9,
    ): List<Macd?> {
        val f = ema(closes, fast)
        val s = ema(closes, slow)
        val line = closes.indices.map { i -> f[i]?.let { a -> s[i]?.let { b -> a - b } } }
        val start = line.indexOfFirst { it != null }
        val out = MutableList<Macd?>(closes.size) { null }
        if (start < 0) return out
        val sig = ema(line.drop(start).map { it!! }, signal)
        for (j in sig.indices) {
            val sv = sig[j] ?: continue
            val m = line[start + j]!!
            out[start + j] = Macd(m, sv, m - sv)
        }
        return out
    }

    /** Wilder ATR: true range, first value the simple average of [period] ranges. */
    fun atr(
        candles: List<Candle>,
        period: Int = 14,
    ): List<Double?> {
        val out = MutableList<Double?>(candles.size) { null }
        if (candles.size < period + 1) return out
        val tr =
            candles.indices.map { i ->
                val c = candles[i]
                if (i == 0) {
                    c.high - c.low
                } else {
                    val pc = candles[i - 1].close
                    maxOf(c.high - c.low, abs(c.high - pc), abs(c.low - pc))
                }
            }
        var prev = tr.subList(1, period + 1).average()
        out[period] = prev
        for (i in period + 1 until candles.size) {
            prev = (prev * (period - 1) + tr[i]) / period
            out[i] = prev
        }
        return out
    }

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
