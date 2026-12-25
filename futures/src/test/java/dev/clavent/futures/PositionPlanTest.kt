package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PositionPlanTest {
    private val hour = Timeframe.H1.millis
    private val plan =
        PositionPlan(
            first = 0.3,
            second = 0.6,
            trim = 0.5,
            trailAtr = 1.5,
            weakCloses = 2,
            holdMinutes = 48 * 60,
            fundingBps8h = 1.0,
        )
    private val p = Position("p", Kind.PAPER, null, "X", Side.LONG, 100.0, 4.0, 95.0, 110.0, 0, 0, management = plan)

    private fun bar(
        price: Double,
        time: Long = 0L,
    ) = Candle(time, price, price + 1, price - 1, price, 1.0)

    /** Hourly candles ending in the forming one at [price]; [closes] are the closed ones before it. */
    private fun bars(
        price: Double,
        vararg closes: Double,
    ) = (closes.toList() + price).mapIndexed { i, value -> bar(value, i * hour) }

    private fun decide(
        position: Position,
        bars: List<Candle>,
        now: Long = bars.last().openTime,
        tick: Double = 0.0,
    ) = position.management!!.decision(position, bars, now, 0.001, tick)

    @Test fun `partial profits and the final target are measured against the original risk`() {
        val first = PaperEngine.manage(p, listOf(bar(103.0)), 0, 0.001)
        assertEquals(2.0, first.qty, 0.0)
        assertEquals(1, first.planStep)
        assertTrue(first.stop > p.entry)
        assertTrue(PaperEngine.simulate(p.entry, first.stop, 1.0, p.side, 0.001).pnl > 0.0)
        assertEquals(first, PaperEngine.manage(first, listOf(bar(103.0)), 0, 0.001))
        val second = PaperEngine.manage(first, listOf(bar(106.0)), 0, 0.001)
        assertEquals(1.0, second.qty, 0.0)
        assertEquals(2, second.planStep)
        val end = PaperEngine.advance(second, listOf(bar(110.0)), 0.001)
        val net = listOf(103.0, 103.0, 106.0, 110.0).sumOf { PaperEngine.simulate(100.0, it, 1.0, Side.LONG, 0.001).pnl }
        assertEquals(net, end.pnl!!, 1e-8)
        assertEquals(net / 20.0, end.r!!, 1e-8)
    }

    @Test fun `a step already taken is not taken again when the size did not change`() {
        // A sale too small for the exchange counts as done and leaves the size as it was.
        val counted = p.copy(originalQty = 4.0, planStep = 1, stop = 101.0)
        assertNull(decide(counted, listOf(bar(104.0))))
        assertEquals(2, (decide(counted, listOf(bar(106.5))) as Management.Trim).step)
    }

    @Test fun `a short position trails down and never back up`() {
        val short = p.copy(side = Side.SHORT, stop = 105.0, tp = 90.0)
        val first = PaperEngine.manage(short, listOf(bar(96.0)), 0, 0.001)
        assertTrue(first.stop < 100.0)
        val bars = List(21) { bar(93.0, (it - 20) * hour) }
        val trailed = PaperEngine.manage(first, bars, 0, 0.001)
        assertTrue(trailed.stop < first.stop)
        assertEquals(trailed.stop, PaperEngine.manage(trailed, listOf(bar(95.0)), 0, 0.001).stop, 0.0)
    }

    @Test fun `the thesis is over only after an hourly close beyond its level`() {
        val held = p.copy(invalidation = 98.0)
        assertEquals(ExitReason.INVALIDATION, (decide(held, bars(97.5, 97.0)) as Management.Exit).reason)
        assertNull("a wick is not a close", decide(held, bars(97.0, 99.0)))
        assertNull("the price came back", decide(held, bars(99.0, 97.0)))
        assertNull("that hour closed before the entry", decide(held.copy(openedAt = hour + 1), bars(97.5, 97.0), now = hour + 2))
        assertNull("without a level there is nothing to check", decide(p, bars(97.5, 97.0)))
        val short = held.copy(side = Side.SHORT, stop = 105.0, tp = 90.0, invalidation = 102.0)
        assertEquals(ExitReason.INVALIDATION, (decide(short, bars(102.5, 103.0)) as Management.Exit).reason)
    }

    @Test fun `the time limit closes what is left and says so`() {
        val late = plan.holdMinutes * 60_000L
        val end = PaperEngine.manage(p, listOf(bar(100.0, late)), late, 0.0)
        assertEquals(ExitReason.TIME, end.exitReason)
        assertEquals(late, end.closedAt)
        // Slippage on both sides, plus two days of funding on 400 USDT.
        assertEquals(-0.4 - 0.24, end.pnl!!, 1e-8)
    }

    @Test fun `closes against the trade end it only in profit`() {
        assertEquals(ExitReason.MOMENTUM, (decide(p, bars(102.5, 105.0, 104.0, 103.0)) as Management.Exit).reason)
        val patient = p.copy(management = plan.copy(weakCloses = 3))
        assertNull(decide(patient, bars(102.5, 105.0, 104.0, 103.0)))
        assertNull("the price turned up again", decide(p, bars(103.5, 105.0, 104.0, 103.0)).takeIf { it is Management.Exit })
        assertNull("a loss belongs to the stop", decide(p, bars(97.0, 99.0, 98.5, 98.0)))
        assertNull("one of the closes is older than the trade", decide(p.copy(openedAt = 2 * hour), bars(102.5, 105.0, 104.0, 103.0)))
    }

    @Test fun `a stop the exchange lost comes back at its level`() {
        val real = p.copy(kind = Kind.REAL, stopKnown = false)
        val guard = decide(real, listOf(bar(99.0))) as Management.Stop
        assertEquals(95.0, guard.price, 0.0)
        assertEquals(ExitReason.STOP, (decide(real, listOf(bar(94.0))) as Management.Exit).reason)
        assertNull("a stop the exchange holds is the exchange's job", decide(p.copy(kind = Kind.REAL), listOf(bar(94.0))))
    }

    @Test fun `the target closes the trade when the exchange holds no order for it`() {
        assertEquals(ExitReason.TP, (decide(p.copy(tpKnown = false), listOf(bar(110.5))) as Management.Exit).reason)
        assertNull(decide(p, listOf(bar(110.5))))
    }

    @Test fun `stops land on the price grid without giving anything away`() {
        val long = decide(p, listOf(bar(104.0)), tick = 0.5) as Management.Stop
        assertEquals("above the break-even", 100.5, long.price, 0.0)
        val short = decide(p.copy(side = Side.SHORT, stop = 105.0, tp = 90.0), listOf(bar(96.0)), tick = 0.5) as Management.Stop
        assertEquals("below the break-even", 99.5, short.price, 0.0)
        val bars = List(21) { bar(106.3, (it - 20) * hour) }
        val trail = decide(p.copy(stop = 101.0, planStep = 2), bars, now = 0, tick = 0.5) as Management.Stop
        assertEquals("106.3 - 1.5 x 2 rounded away from the price", 103.0, trail.price, 0.0)
    }

    @Test fun `a real break-even pays for the exit slippage but not for an entry already paid`() {
        val virtual = plan.breakeven(p, 0.001)
        val real = plan.breakeven(p.copy(kind = Kind.REAL), 0.001)
        assertTrue("$real < $virtual", real < virtual)
        val perUnit = real * (1 - PaperEngine.SLIPPAGE) - 100.0 - (100.0 + real) * 0.0005 - 100.0 * 0.0001 * 6
        assertEquals(0.0, perUnit, 1e-9)
    }

    @Test fun `nothing is sold before the stop can stand at break-even`() {
        val near = p.copy(tp = 100.5)
        assertNull(decide(near, listOf(bar(100.2))))
    }

    @Test fun `an unclear position or an old candle decides nothing`() {
        val bars = listOf(bar(106.0))
        assertNull(decide(p.copy(pendingUntil = 100), bars))
        assertNull(decide(p.copy(closedAt = 1), bars))
        assertNull(decide(p.copy(unfilled = true), bars))
        assertNull(decide(p.copy(reconciliationUnknown = true), bars))
        assertNull(decide(p, bars, now = hour))
        assertNull(plan.decision(p, emptyList(), 0, 0.001))
    }

    @Test fun `a plan outside its limits is refused`() {
        assertThrows(IllegalArgumentException::class.java) { plan.copy(second = 0.2) }
        assertThrows(IllegalArgumentException::class.java) { plan.copy(trim = 0.9) }
        assertThrows(IllegalArgumentException::class.java) { plan.copy(trailAtr = 0.1) }
        assertThrows(IllegalArgumentException::class.java) { plan.copy(weakCloses = 1) }
        assertThrows(IllegalArgumentException::class.java) { plan.copy(holdMinutes = 0) }
        assertThrows(IllegalArgumentException::class.java) { plan.copy(first = Double.NaN) }
    }
}
