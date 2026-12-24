package dev.clavent.futures

import java.lang.ref.SoftReference

/** The closed candles of one coin without holes, and the candle that is forming now. */
class CandleRun(
    val bars: Bars,
    val forming: Candle?,
)

/**
 * Past candles for the strategy lab and the live runner. What was loaded is kept: testing the next rule on the same coins
 * asks the exchange nothing until a candle closes, then only for the new ones. The memory is given back when Android needs it.
 */
class CandleHistory(
    /** symbol, timeframe, limit, newest open time (null = now); oldest first, as Binance answers. */
    private val fetch: (String, Timeframe, Int, Long?) -> List<Candle>,
    private val clock: () -> Long,
    private val funding: FundingHistory? = null,
) {
    private val kept = HashMap<Pair<String, Timeframe>, SoftReference<List<Candle>>>()

    /** Coins whose first candle ever is already loaded, so nothing older is asked for again. */
    private val whole = mutableSetOf<Pair<String, Timeframe>>()

    /** The last [count] closed candles or fewer when the coin is younger; null when there is no usable recent history. */
    @Synchronized
    fun load(
        symbol: String,
        timeframe: Timeframe,
        count: Int,
    ): CandleRun? {
        val key = symbol to timeframe
        val rows = extended(kept[key]?.get().orEmpty(), symbol, timeframe, count)
        kept[key] = SoftReference(rows)
        val now = clock()
        val closed = rows.filter { it.openTime + timeframe.millis <= now }
        val run = unbroken(closed, timeframe)
        if (run.isEmpty() || run.last().openTime + 2 * timeframe.millis <= now) return null
        val shown = run.takeLast(count)
        val rates = funding?.let { source -> { source.load(symbol, shown.first().openTime) } }
        return CandleRun(Bars(symbol, shown, timeframe, rates), rows.lastOrNull()?.takeIf { it.openTime + timeframe.millis > now })
    }

    private fun extended(
        have: List<Candle>,
        symbol: String,
        timeframe: Timeframe,
        count: Int,
    ): List<Candle> {
        val now = clock()
        val rows = have.toMutableList()
        val missed = if (rows.isEmpty()) PAGE.toLong() else (now - rows.last().openTime) / timeframe.millis + 1
        if (missed >= PAGE) rows.clear()
        // While the newest kept candle is still forming, every closed one is here already. Once it closed it is read again.
        if (rows.isEmpty() || rows.last().openTime + timeframe.millis <= now) {
            merge(rows, fetch(symbol, timeframe, if (rows.isEmpty()) minOf(count + 1, PAGE) else missed.toInt() + 1, null))
        }
        if (have.isEmpty() || missed >= PAGE) whole -= symbol to timeframe
        while (rows.isNotEmpty() && rows.size <= count && symbol to timeframe !in whole) {
            val before = rows.size
            val wanted = (count + 1 - rows.size).coerceIn(MIN_REQUEST, PAGE)
            merge(rows, fetch(symbol, timeframe, wanted, rows.first().openTime - 1))
            if (rows.size - before < wanted) whole += symbol to timeframe
        }
        return if (rows.size > KEEP) rows.subList(rows.size - KEEP, rows.size).toList() else rows
    }

    private fun merge(
        rows: MutableList<Candle>,
        more: List<Candle>,
    ) {
        if (more.isEmpty()) return
        val merged = (rows.associateBy { it.openTime } + more.associateBy { it.openTime }).toSortedMap()
        rows.clear()
        rows += merged.values
    }

    /** The candles after the last hole or unusable price. */
    private fun unbroken(
        closed: List<Candle>,
        timeframe: Timeframe,
    ): List<Candle> {
        var start = 0
        for (i in closed.indices) {
            val c = closed[i]
            val usable = listOf(c.open, c.high, c.low, c.close).all { it.isFinite() && it > 0 } && c.volume.isFinite()
            if (!usable) {
                start = i + 1
            } else if (i > start && c.openTime - closed[i - 1].openTime != timeframe.millis) {
                start = i
            }
        }
        return closed.subList(start, closed.size)
    }

    private companion object {
        const val PAGE = 1_500
        const val MIN_REQUEST = 100
        const val KEEP = 8_000
    }
}
