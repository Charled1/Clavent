package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Test

class ExchangeExitReasonTest {
    private fun position(
        side: Side = Side.LONG,
        stop: Double = 95.0,
        tp: Double = 110.0,
    ) = Position(
        id = "p1",
        kind = Kind.REAL,
        proposalId = null,
        symbol = "BTCUSDT",
        side = side,
        entry = 100.0,
        qty = 1.0,
        stop = stop,
        tp = tp,
        openedAt = 1_700_000_000_000L,
        lastCandleTime = 1_700_000_000_000L,
        stopKnown = true,
        tpKnown = true,
        originalQty = 1.0,
    )

    @Test fun `long exit at take profit is TP`() {
        assertEquals(ExitReason.TP, exchangeExitReason(position(), 110.0))
    }

    @Test fun `long exit slipped slightly past stop is STOP`() {
        assertEquals(ExitReason.STOP, exchangeExitReason(position(), 94.5))
    }

    @Test fun `long exit within tolerance before stop is STOP`() {
        // Stop at 95, tolerance is 10% of the 5.0 entry-to-stop distance (0.5): 95.4 still counts.
        assertEquals(ExitReason.STOP, exchangeExitReason(position(), 95.4))
    }

    @Test fun `long exit within tolerance before take profit is TP`() {
        // TP at 110, tolerance is 10% of the 10.0 entry-to-TP distance (1.0): 109.2 still counts.
        assertEquals(ExitReason.TP, exchangeExitReason(position(), 109.2))
    }

    @Test fun `short exit at take profit is TP`() {
        val short = position(side = Side.SHORT, stop = 105.0, tp = 90.0)
        assertEquals(ExitReason.TP, exchangeExitReason(short, 90.0))
    }

    @Test fun `short exit at stop is STOP`() {
        val short = position(side = Side.SHORT, stop = 105.0, tp = 90.0)
        assertEquals(ExitReason.STOP, exchangeExitReason(short, 105.0))
    }

    @Test fun `short exit slipped slightly past stop is STOP`() {
        val short = position(side = Side.SHORT, stop = 105.0, tp = 90.0)
        assertEquals(ExitReason.STOP, exchangeExitReason(short, 105.4))
    }

    @Test fun `exit in the middle is MANUAL`() {
        assertEquals(ExitReason.MANUAL, exchangeExitReason(position(), 102.0))
        val short = position(side = Side.SHORT, stop = 105.0, tp = 90.0)
        assertEquals(ExitReason.MANUAL, exchangeExitReason(short, 98.0))
    }

    @Test fun `exit at unknown take profit is MANUAL`() {
        assertEquals(ExitReason.MANUAL, exchangeExitReason(position().copy(tpKnown = false), 110.0))
    }

    @Test fun `exit at unknown stop is MANUAL`() {
        assertEquals(ExitReason.MANUAL, exchangeExitReason(position().copy(stopKnown = false), 95.0))
    }
}
