package dev.clavent.futures

import kotlinx.serialization.Serializable

/** One exchange candle (Binance kline). Times are epoch milliseconds of the candle's open. */
@Serializable
data class Candle(
    val openTime: Long,
    val open: Double,
    val high: Double,
    val low: Double,
    val close: Double,
    val volume: Double,
    val takerBuy: Double? = null,
)

internal fun Candle.delta(): Double? = takerBuy?.takeIf { it in 0.0..volume && volume.isFinite() }?.let { it - (volume - it) }

enum class Timeframe(val binance: String, val millis: Long) {
    M15("15m", 15 * 60_000L),
    H1("1h", 60 * 60_000L),
    H4("4h", 4 * 60 * 60_000L),
    D1("1d", 24 * 60 * 60_000L),
}

enum class Side { LONG, SHORT }

enum class Trend { UP, DOWN, FLAT }
