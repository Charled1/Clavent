package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StrategySimulatorTest {
    @Test fun exitsDependOnlyOnClosedSignalHistory() {
        val up = List(22) { i -> Candle(i * hour, 99.0 + i, 101.0 + i, 99.0 + i, 100.0 + i, 1.0) }

        fun play(
            rows: List<Candle>,
            adaptive: Boolean,
        ): StrategyTrade {
            val bars = Bars("ETHUSDT", rows, Timeframe.H1)
            return StrategySimulator.run("s", plan.copy(adaptiveExits = adaptive), bars, long(20)(bars), 0.0).single()
        }
        val fixed = play(up, false)
        val trend = play(up, true)
        assertEquals(MarketRegime.UP, trend.regime)
        assertEquals(fixed.stop, trend.stop, 0.0)
        assertEquals((fixed.target - fixed.entry) * 1.25, trend.target - trend.entry, 1e-9)
        val future = up.dropLast(1) + up.last().copy(high = 1000.0, low = 1.0)
        assertEquals(trend.target, play(future, true).target, 0.0)
        assertEquals(MarketRegime.DOWN, play(up.reversed().mapIndexed { i, c -> c.copy(openTime = i * hour) }, true).regime)
        assertEquals(MarketRegime.RANGE, play(flat(22), true).regime)
        val shock = flat(20).toMutableList().next(100.0, 110.0, 98.0, 100.0).next(100.0, 101.0, 99.0, 100.0)
        val wide = play(shock, true)
        assertEquals(MarketRegime.SHOCK, wide.regime)
        assertEquals((100 - play(shock, false).stop) * 1.25, 100 - wide.stop, 1e-9)
    }

    @Test fun bestDayExclusionRemovesAllCoinsOfThatDay() {
        val score = StrategyScore.of(listOf(trade(1, 2.0), trade(1, 3.0, "BTCUSDT"), trade(2, -1.0)))
        assertEquals(2, score.entryDays)
        assertEquals(-1.0, score.withoutBestDayR!!, 0.0)
    }

    @Test fun targetGapPrecedesLaterStopInBothDirections() {
        val up = flat(21).toMutableList().next(105.0, 106.0, 97.0, 98.0)
        val down = flat(21).toMutableList().next(95.0, 103.0, 94.0, 101.0)
        for (trade in listOf(run(up, long(19)).single(), run(down, short(19)).single())) {
            assertEquals(StrategyExit.TARGET, trade.reason)
            assertEquals(trade.target, trade.exit!!, 0.0)
        }
    }

    @Test fun controlMatchesCoinAndSideMixWithoutBorrowingOtherReturns() {
        val x = StrategyTrade("s", "X", Side.LONG, 0, 10.0, 9.0, 12.0, 1.0, exitAt = 1)
        val y = x.copy(symbol = "Y", r = -2.0)
        val short = x.copy(side = Side.SHORT, r = 3.0)
        val controls = mapOf(Side.LONG to listOf(x, y, y), Side.SHORT to listOf(short))
        val sample = StrategyLab.Sample(emptyList(), controls, emptyList(), emptyList(), 0, 2, 3)
        assertEquals(0.75, sample.anyEntry(listOf(x, x, y, short), sample::practice), 1e-9)
    }

    private val hour = Timeframe.H1.millis
    private val plan = StrategyPlan(Timeframe.H1, long = "close > 0", stopAtr = 1.0, targetR = 2.0, maxBars = 5)

    /** Flat candles with a true range of 2, so ATR is 2 and the stop is 2 away from the entry. */
    private fun flat(count: Int) = List(count) { Candle(it * hour, 100.0, 101.0, 99.0, 100.0, 1.0) }

    private fun MutableList<Candle>.next(
        open: Double,
        high: Double,
        low: Double,
        close: Double,
    ) = apply { this += Candle(size * hour, open, high, low, close, 1.0) }

    private fun long(at: Int) = { bars: Bars -> Signals(BooleanArray(bars.size) { it == at }, null) }

    private fun short(at: Int) = { bars: Bars -> Signals(null, BooleanArray(bars.size) { it == at }) }

    private fun run(
        rows: List<Candle>,
        signals: (Bars) -> Signals,
        after: Long = Long.MIN_VALUE,
        held: StrategyTrade? = null,
        forming: Candle? = null,
        fee: Double = 0.0,
    ): List<StrategyTrade> {
        val bars = Bars("ETHUSDT", rows, Timeframe.H1)
        return StrategySimulator.run("S1", plan, bars, signals(bars), fee, after, held, forming)
    }

    @Test fun `a signal opens on the next candle's open with the stop and target the plan asks for`() {
        val rows = flat(20).toMutableList().next(100.5, 101.0, 100.0, 100.8).next(100.8, 105.0, 100.0, 104.0)
        val trade = run(rows, long(19)).single()
        assertEquals(20 * hour, trade.entryAt)
        assertEquals(100.5, trade.entry, 1e-9)
        assertEquals(98.5, trade.stop, 1e-9)
        assertEquals(104.5, trade.target, 1e-9)
        assertEquals(StrategyExit.TARGET, trade.reason)
        assertEquals(22 * hour, trade.exitAt)
        assertTrue("costs come off the two R", trade.r in 1.8..1.99)
    }

    @Test fun `a short mirrors a long`() {
        val rows = flat(20).toMutableList().next(100.0, 101.0, 99.5, 100.0).next(100.0, 100.5, 95.0, 96.0)
        val trade = run(rows, short(19)).single()
        assertEquals(102.0, trade.stop, 1e-9)
        assertEquals(96.0, trade.target, 1e-9)
        assertEquals(StrategyExit.TARGET, trade.reason)
    }

    @Test fun `the stop counts when one candle touches both, and a gap fills at the open`() {
        val both = flat(20).toMutableList().next(100.0, 110.0, 90.0, 100.0)
        assertEquals(StrategyExit.STOP, run(both, long(19)).single().reason)
        val gap = flat(20).toMutableList().next(100.0, 101.0, 99.0, 100.0).next(94.0, 95.0, 93.0, 94.0)
        val trade = run(gap, long(19)).single()
        assertEquals(94.0, trade.exit!!, 1e-9)
        assertTrue("a gap costs more than the planned 1R", trade.r < -2.9)
    }

    @Test fun `time ends a trade that went nowhere, and one coin holds one trade at a time`() {
        val trades = run(flat(40), { Signals.always(Side.LONG, it) })
        assertEquals(StrategyExit.TIME, trades.first().reason)
        trades.zipWithNext { a, b -> assertTrue(b.entryAt >= a.exitAt!!) }
        assertEquals(5 * hour, trades.first().exitAt!! - trades.first().entryAt)
    }

    @Test fun `a candle that fires both ways is skipped`() {
        assertTrue(run(flat(40), { Signals(BooleanArray(it.size) { true }, BooleanArray(it.size) { true }) }).isEmpty())
    }

    @Test fun `commission, slippage and a long's funding are paid`() {
        val rows = flat(40)
        val free = run(rows, long(19)).single().r
        val paid = run(rows, long(19), fee = 0.001).single().r
        // 0.1 % of 100 on a risk of 2.
        assertEquals(0.05, free - paid, 1e-3)
        val short = run(rows, short(19)).single().r
        assertTrue("a long pays funding, a short is not credited", free < short)
    }

    @Test fun `a live signal opens on the forming candle and is followed to the same end as a test`() {
        val rows = flat(20).toMutableList().next(100.5, 101.0, 100.0, 100.8).next(100.8, 102.0, 100.0, 101.5).next(101.5, 106.0, 101.0, 105.0)
        val atOnce = run(rows, long(19)).single()

        var held: StrategyTrade? = null
        var judged = 18 * hour
        for (closed in 20..rows.size) {
            val forming = rows.getOrNull(closed) ?: Candle(closed * hour, 105.0, 105.0, 105.0, 105.0, 1.0)
            val trades = run(rows.take(closed), long(19), judged, held, forming)
            held = trades.single()
            judged = (closed - 1) * hour
            if (closed == 20) {
                assertTrue(held!!.open)
                assertEquals(20 * hour, held!!.entryAt)
            }
        }
        assertEquals(atOnce, held)
    }

    @Test fun `an open trade shows where it stands now`() {
        val rows = flat(20).toMutableList().next(100.0, 101.0, 99.5, 100.5)
        val trade = run(rows, long(19), forming = Candle(21 * hour, 100.5, 103.0, 100.0, 103.0, 1.0)).single()
        assertTrue(trade.open)
        assertNull(trade.reason)
        assertTrue(trade.r in 1.3..1.5)
        assertFalse(trade.counts)
    }

    @Test fun `a trade whose candles are gone is closed as unknown and never counted`() {
        val held = StrategyTrade("S1", "ETHUSDT", Side.LONG, 3 * hour, 100.0, 98.0, 104.0, 0.0)
        val later = flat(40).drop(10)
        val trades = run(later, { Signals(BooleanArray(it.size), null) }, after = 20 * hour, held = held)
        assertEquals(StrategyExit.UNKNOWN, trades.single().reason)
        assertFalse(trades.single().counts)
        assertEquals(0, StrategyScore.of(trades).trades)
    }

    @Test fun simultaneousExitsDoNotInventADrawdown() {
        val rows = listOf(trade(1, -2.0), trade(1, 3.0, "BTCUSDT"), trade(2, -0.5))
        assertEquals(0.5, StrategyScore.of(rows).maxDrawdownR, 1e-9)
        assertEquals(listOf(0.0, 1.0, 0.5), StrategyScore.curve(rows.reversed()))
    }

    private fun trade(
        day: Int,
        r: Double,
        symbol: String = "ETHUSDT",
    ) = StrategyTrade("S1", symbol, Side.LONG, day * 24 * hour, 100.0, 98.0, 104.0, r, (day * 24 + 1) * hour, 100.0, StrategyExit.TIME)

    @Test fun `the score reads average, wins and the deepest fall`() {
        val score = StrategyScore.of(listOf(1.0, 2.0, -1.0, -1.5, 3.0, -0.5).mapIndexed { i, r -> trade(i, r) })
        assertEquals(6, score.trades)
        assertEquals(0.5, score.avgR, 1e-9)
        assertEquals(0.5, score.winRate, 1e-9)
        assertEquals(2.5, score.maxDrawdownR, 1e-9)
        assertEquals(3.0, score.totalR, 1e-9)
    }

    @Test fun `coins that move together on one day do not count as independent proof`() {
        val alone = (0 until 10).map { trade(it, if (it % 2 == 0) 2.0 else -1.0) }
        val copied = (1..4).flatMap { c -> alone.map { it.copy(symbol = "C$c") } }
        val once = StrategyScore.of(alone)
        val four = StrategyScore.of(copied)
        assertEquals(once.avgR, four.avgR, 1e-9)
        assertEquals("four copies prove as much as one", once.z, four.z, 1e-9)
        assertNull("four days prove nothing", StrategyScore.of(alone.take(4)).error)
    }

    @Test fun `two scores join into one`() {
        val rows = (0 until 40).map { trade(it, if (it % 3 == 0) 2.0 else -0.5) }
        val whole = StrategyScore.of(rows)
        val joined = StrategyScore.of(rows.take(21)) + StrategyScore.of(rows.drop(21))
        assertEquals(whole.trades, joined.trades)
        assertEquals(whole.avgR, joined.avgR, 1e-9)
        assertEquals(whole.winRate, joined.winRate, 1e-9)
        assertEquals(whole.error!!, joined.error!!, 0.01)
        assertEquals(whole, whole + StrategyScore.NONE)
    }

    @Test fun `a long history is thinned for the chart but keeps its ends`() {
        val rows = (0 until 500).map { trade(it, 0.1) }
        val curve = StrategyScore.curve(rows)
        assertEquals(40, curve.size)
        assertEquals(0.0, curve.first(), 1e-9)
        assertEquals(50.0, curve.last(), 1e-6)
    }
}
