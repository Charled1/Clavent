package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CandleHistoryTest {
    private val hour = Timeframe.H1.millis

    /** An exchange that started listing the coin at [first] and answers like Binance: newest [limit], oldest first. */
    private inner class Exchange(
        var now: Long,
        val first: Long = 0,
        val hole: Long? = null,
    ) {
        val asked = mutableListOf<Int>()

        fun fetch(
            limit: Int,
            end: Long?,
        ): List<Candle> {
            asked += limit
            val last = minOf(end ?: Long.MAX_VALUE, now) / hour
            return (maxOf(first / hour, last - limit + 1)..last).map { Candle(it * hour, 1.0, 2.0, 0.5, 1.5, 1.0) }.filter { it.openTime != hole }
        }

        fun history() = CandleHistory({ _, _, limit, end -> fetch(limit, end) }, { now })
    }

    @Test fun `a long history is read in pages and the forming candle stays apart`() {
        val exchange = Exchange(now = 10_000 * hour + hour / 2)
        val run = exchange.history().load("ETHUSDT", Timeframe.H1, 4_500)!!
        assertEquals(4_500, run.bars.size)
        assertEquals(9_999 * hour, run.bars.time.last())
        assertEquals(10_000 * hour, run.forming!!.openTime)
        assertTrue(exchange.asked.all { it <= 1_500 })
    }

    @Test fun `the next look only asks for what is new`() {
        val exchange = Exchange(now = 10_000 * hour + 1)
        val history = exchange.history()
        history.load("ETHUSDT", Timeframe.H1, 4_500)
        exchange.asked.clear()
        history.load("ETHUSDT", Timeframe.H1, 4_500)
        assertTrue("the next rule within the same candle costs no request", exchange.asked.isEmpty())
        exchange.now += 3 * hour
        val run = history.load("ETHUSDT", Timeframe.H1, 4_500)!!
        assertEquals(10_002 * hour, run.bars.time.last())
        assertEquals(4_500, run.bars.size)
        assertEquals(1, exchange.asked.size)
        assertTrue(exchange.asked.single() < 10)
    }

    @Test fun `a young coin gives what it has and is not asked for more each time`() {
        val exchange = Exchange(now = 10_000 * hour + 1, first = 9_000 * hour)
        val history = exchange.history()
        assertEquals(1_000, history.load("NEWUSDT", Timeframe.H1, 4_500)!!.bars.size)
        exchange.asked.clear()
        exchange.now += hour
        assertNotNull(history.load("NEWUSDT", Timeframe.H1, 4_500))
        assertEquals(1, exchange.asked.size)
    }

    @Test fun `only the candles after a hole are used, and an old end is refused`() {
        val holed = Exchange(now = 1_000 * hour + 1, hole = 900 * hour)
        assertEquals(901 * hour, holed.history().load("ETHUSDT", Timeframe.H1, 500)!!.bars.time.first())
        val stopped = CandleHistory({ _, _, _, _ -> listOf(Candle(10 * hour, 1.0, 1.0, 1.0, 1.0, 1.0)) }, { 1_000 * hour })
        assertNull(stopped.load("OLDUSDT", Timeframe.H1, 100))
        assertNull(CandleHistory({ _, _, _, _ -> emptyList() }, { hour }).load("NONE", Timeframe.H1, 100))
    }
}
