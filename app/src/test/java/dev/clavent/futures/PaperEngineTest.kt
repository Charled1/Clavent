package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaperEngineTest {
    private fun position(
        side: Side = Side.LONG,
        entry: Double = 100.0,
        stop: Double = 95.0,
        tp: Double = 110.0,
        qty: Double = 1.0,
        lastCandleTime: Long = 0L,
    ) = Position(
        id = "P1",
        kind = Kind.PAPER,
        proposalId = "proposal-1",
        symbol = "BTCUSDT",
        side = side,
        entry = entry,
        qty = qty,
        stop = stop,
        tp = tp,
        openedAt = 0L,
        lastCandleTime = lastCandleTime,
    )

    private fun candle(
        openTime: Long,
        high: Double,
        low: Double,
    ) = Candle(openTime, 100.0, high, low, 100.0, 1.0)

    @Test fun `candles do not move a paper entry that still waits`() {
        val waiting = position().copy(pendingUntil = 1_000L)
        assertEquals(waiting, PaperEngine.advance(waiting, listOf(candle(1_000, 111.0, 94.0)), 0.001))
    }

    @Test fun `a candle still forming is looked at again`() {
        val early = PaperEngine.advance(position(), listOf(candle(1_000, 101.0, 99.0)), 0.001)
        assertNull(early.closedAt)
        val later = PaperEngine.advance(early, listOf(candle(1_000, 101.0, 94.0), candle(2_000, 111.0, 99.0)), 0.001)
        assertEquals(ExitReason.STOP, later.exitReason)
    }

    @Test fun `a finished candle is not looked at twice`() {
        val first = PaperEngine.advance(position(), listOf(candle(1_000, 101.0, 99.0), candle(2_000, 101.0, 99.0)), 0.001)
        assertEquals(1_000L, first.lastCandleTime)
    }

    @Test fun `in the candle the position opened in only the live price counts`() {
        // Its high and low may be from before the entry.
        val opened = position(lastCandleTime = 1_500L).copy(openedAt = 1_500L)
        assertNull(PaperEngine.advance(opened, listOf(candle(1_000, 111.0, 94.0)), 0.001).closedAt)
        val stopped = PaperEngine.advance(opened, listOf(candle(1_000, 111.0, 94.0).copy(close = 94.5)), 0.001)
        assertEquals(ExitReason.STOP, stopped.exitReason)
        assertEquals(1_500L, stopped.closedAt)
    }

    @Test fun `long hits tp on high`() {
        val result = PaperEngine.advance(position(), listOf(candle(1_000, 111.0, 99.0)), 0.001)
        assertEquals(ExitReason.TP, result.exitReason)
        assertEquals(1_000L, result.closedAt)
        assertEquals(110.0 * (1.0 - PaperEngine.SLIPPAGE), result.exit!!, 1e-9)
    }

    @Test fun `short hits stop on high`() {
        val result =
            PaperEngine.advance(
                position(side = Side.SHORT, stop = 105.0, tp = 90.0),
                listOf(candle(1_000, 106.0, 89.0)),
                0.001,
            )
        assertEquals(ExitReason.STOP, result.exitReason)
        assertEquals(105.0 * (1.0 + PaperEngine.SLIPPAGE), result.exit!!, 1e-9)
    }

    @Test fun `same candle touching stop and tp counts as stop`() {
        val result = PaperEngine.advance(position(), listOf(candle(1_000, 111.0, 94.0)), 0.001)
        assertEquals(ExitReason.STOP, result.exitReason)
        assertEquals(95.0 * (1.0 - PaperEngine.SLIPPAGE), result.exit!!, 1e-9)
    }

    @Test fun `pnl includes fee and slippage`() {
        val result = PaperEngine.advance(position(), listOf(candle(1_000, 111.0, 99.0)), 0.001)
        val expected =
            110.0 * (1.0 - PaperEngine.SLIPPAGE) -
                100.0 * (1.0 + PaperEngine.SLIPPAGE) -
                (100.0 + 110.0) * 0.001 / 2.0
        assertEquals(expected, result.pnl!!, 1e-6)
        assertEquals(expected / (100.0 - 95.0), result.r!!, 1e-6)
    }

    @Test fun `paperResumesFromLastCandle`() {
        val initial = position(lastCandleTime = 1_000)
        val candles = listOf(candle(1_000, 111.0, 99.0), candle(2_000, 101.0, 99.0))
        val result = PaperEngine.advance(initial, candles, 0.001)
        assertNull(result.closedAt)
        // The newest candle may still be forming, so it is not marked as done.
        assertEquals(1_000L, result.lastCandleTime)
        assertEquals(result, PaperEngine.advance(result, candles, 0.001))
    }

    @Test fun `short pnl follows the short direction`() {
        val result =
            PaperEngine.advance(
                position(side = Side.SHORT, entry = 100.0, stop = 105.0, tp = 90.0),
                listOf(candle(1_000, 80.0, 89.0)),
                0.001,
            )
        assertTrue(result.pnl!! > 0.0)
        assertTrue(result.r!! > 0.0)
    }

    @Test fun `closed position is unchanged by more candles`() {
        val closed = PaperEngine.advance(position(), listOf(candle(1_000, 111.0, 99.0)), 0.001)
        val result = PaperEngine.advance(closed, listOf(candle(2_000, 80.0, 70.0)), 0.001)
        assertEquals(closed, result)
    }
}
