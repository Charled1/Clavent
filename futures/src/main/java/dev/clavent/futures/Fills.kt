package dev.clavent.futures

import java.lang.ref.SoftReference

/**
 * How a trade ends inside a candle, the same for the lab, a virtual trade and what is expected of a real one (ADR-0103).
 * A stop is a market order once its price is crossed: when a candle opens beyond it, the open is what is paid, not the
 * stop. A target never pays more than its price. When a candle touches both, the stop counts, unless it opened at the target.
 */
internal object Fills {
    data class Exit(
        val price: Double,
        val target: Boolean,
    )

    /** [open] is null when it may be older than the trade; then only [low] and [high] speak. */
    fun exit(
        side: Side,
        stop: Double,
        target: Double,
        open: Double?,
        low: Double,
        high: Double,
    ): Exit? {
        val long = side == Side.LONG
        val stopped = if (long) low <= stop else high >= stop
        val reached = if (long) high >= target else low <= target
        return when {
            open != null && (if (long) open >= target else open <= target) -> Exit(target, true)
            stopped ->
                Exit(
                    if (open == null) {
                        stop
                    } else if (long) {
                        minOf(open, stop)
                    } else {
                        maxOf(open, stop)
                    },
                    false,
                )
            reached -> Exit(target, true)
            else -> null
        }
    }
}

/** What holding a coin really cost: each payment's time and rate, oldest first. Above zero longs pay shorts. */
class FundingRates(
    /** Payments before this are not known. */
    private val from: Long,
    private val until: Long,
    private val rows: List<Pair<Long, Double>>,
) {
    /** What [side] paid between the two times as a share of the position's worth, below zero when it was paid. Null when unknown. */
    fun paid(
        side: Side,
        since: Long,
        to: Long,
    ): Double? {
        if (since < from || to > until) return null
        val longs = rows.sumOf { (at, rate) -> if (at > since && at <= to) rate else 0.0 }
        return if (side == Side.LONG) longs else -longs
    }
}

/** Past funding payments, asked once per coin and then only for the new ones. Null when the exchange did not answer. */
class FundingHistory(
    /** symbol, from; oldest first, at most [PAGE] rows. */
    private val fetch: (String, Long) -> List<Pair<Long, Double>>,
    private val clock: () -> Long,
) {
    private class Kept(
        val from: Long,
        val until: Long,
        val rows: List<Pair<Long, Double>>,
    )

    private val kept = HashMap<String, SoftReference<Kept>>()

    @Synchronized
    fun load(
        symbol: String,
        from: Long,
    ): FundingRates? {
        val now = clock()
        val have = kept[symbol]?.get()?.takeIf { it.from <= from }
        if (have != null && now / STEP == have.until / STEP) return FundingRates(have.from, now, have.rows)
        val rows = have?.rows.orEmpty().toMutableList()
        val start = have?.from ?: from
        try {
            var next = have?.until?.plus(1) ?: from
            repeat(MAX_PAGES) {
                val page = fetch(symbol, next).filter { it.first >= next && it.second.isFinite() }.sortedBy { it.first }
                rows += page
                if (page.size < PAGE) {
                    kept[symbol] = SoftReference(Kept(start, now, rows))
                    return FundingRates(start, now, rows)
                }
                next = page.last().first + 1
            }
        } catch (_: BinanceError) {
            // The usual rate stands in for what could not be read.
        }
        return null
    }

    companion object {
        const val PAGE = 1_000
        private const val MAX_PAGES = 20

        /** No coin settles more often than hourly. */
        private const val STEP = 60 * 60_000L
    }
}
