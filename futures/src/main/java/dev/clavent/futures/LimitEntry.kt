package dev.clavent.futures

import java.math.BigDecimal
import java.math.RoundingMode

/** Binance GTD requires a deadline strictly more than 600 seconds ahead. */
object LimitEntry {
    const val MIN_WAIT_MINUTES = 11

    // Stored proposals and strategies from before per-order expiry.
    const val LEGACY_MINUTES = 240

    fun toTick(
        price: Double,
        tickSize: Double,
    ): Double {
        if (!price.isFinite() || !tickSize.isFinite() || tickSize <= 0.0) return price
        val tick = BigDecimal.valueOf(tickSize)
        return BigDecimal.valueOf(price).divide(tick, 0, RoundingMode.HALF_UP).multiply(tick).toDouble()
    }

    /**
     * Protective stop moved to the tick grid (G1/D6): away from loosening what the user
     * confirmed — LONG stops round down, SHORT stops round up — so Binance cannot reject
     * an off-grid trigger price (-4014) and the sent stop is never looser than confirmed.
     */
    fun stopToTick(
        price: Double,
        tickSize: Double,
        side: Side,
    ): Double = toTickDirectional(price, tickSize, if (side == Side.LONG) RoundingMode.FLOOR else RoundingMode.CEILING)

    /** Take-profit moved to the tick grid away from the entry (LONG up, SHORT down). */
    fun tpToTick(
        price: Double,
        tickSize: Double,
        side: Side,
    ): Double = toTickDirectional(price, tickSize, if (side == Side.LONG) RoundingMode.CEILING else RoundingMode.FLOOR)

    private fun toTickDirectional(
        price: Double,
        tickSize: Double,
        mode: RoundingMode,
    ): Double {
        if (!price.isFinite() || !tickSize.isFinite() || tickSize <= 0.0) return price
        val tick = BigDecimal.valueOf(tickSize)
        return BigDecimal.valueOf(price).divide(tick, 0, mode).multiply(tick).toDouble()
    }

    /** How far the price still has to go to [entry], in percent of the price; negative = down. */
    fun distancePct(
        entry: Double,
        price: Double,
    ): Double = (entry - price) / price * 100.0

    /** The price is beyond the stop or the target, so the setup is over. */
    fun passed(
        side: Side,
        stop: Double,
        tp: Double,
        price: Double,
    ): Boolean = if (side == Side.LONG) price <= stop || price >= tp else price >= stop || price <= tp

    fun targetReached(
        side: Side,
        tp: Double,
        price: Double,
    ): Boolean = if (side == Side.LONG) price >= tp else price <= tp
}
