package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** User report 2026-12-05: an instant virtual entry is a near-certain win and fakes the lessons; fill only on a real touch. */
class PaperFillTest {
    private val placed = 600_000L // placed 10 min in, mid-candle
    private val minute = 60_000L

    private fun waiting(
        side: Side = Side.LONG,
        kind: Kind = Kind.PAPER,
    ) = Position(
        id = "P1",
        kind = kind,
        proposalId = "proposal-1",
        symbol = "BTCUSDT",
        side = side,
        entry = 100.0,
        qty = 1.0,
        stop = if (side == Side.LONG) 95.0 else 105.0,
        tp = if (side == Side.LONG) 110.0 else 90.0,
        openedAt = placed,
        lastCandleTime = placed,
        pendingUntil = placed + 240 * 60_000L,
    )

    private fun m(
        openTime: Long,
        high: Double,
        low: Double,
        close: Double = (high + low) / 2,
    ) = Candle(openTime, close, high, low, close, 1.0)

    @Test fun latePollCannotUseThePartOfACandleAfterExpiry() {
        val deadline = placed + minute + 10_000L
        val p = waiting().copy(pendingUntil = deadline)
        val touch = m(placed + minute, 101.0, 99.0)
        val expired = PaperEngine.fill(p, listOf(touch), deadline + minute)
        assertTrue(expired.unfilled)
        assertEquals(deadline, expired.closedAt)
        assertNull(PaperEngine.fill(p, listOf(touch), deadline - 1L).pendingUntil)
        assertEquals(p, PaperEngine.fill(p, listOf(touch), placed))
    }

    @Test fun `price never came to the limit - still waiting`() {
        val p = waiting()
        val out = PaperEngine.fill(p, listOf(m(placed + minute, 104.0, 101.0), m(placed + 2 * minute, 103.0, 100.5)), placed + 3 * minute)
        assertEquals(p, out)
    }

    @Test fun `a minute low touching the limit fills it at the limit, at that minute`() {
        for (kind in listOf(Kind.PAPER, Kind.EXPERIMENT, Kind.SHADOW)) {
            val out = PaperEngine.fill(waiting(kind = kind), listOf(m(placed + minute, 103.0, 101.0), m(placed + 2 * minute, 101.0, 99.9)), placed + 5 * minute)
            assertNull(out.pendingUntil)
            assertEquals(100.0, out.entry, 0.0)
            assertEquals(placed + 2 * minute, out.openedAt)
            assertEquals(placed + 2 * minute, out.lastCandleTime)
            assertTrue(!out.unfilled)
        }
    }

    @Test fun `the minute the order was placed in counts only by its close`() {
        // Its low may be from before the order existed.
        val before = m(placed - 10_000L, 103.0, 99.0, close = 101.0)
        assertEquals(waiting(), PaperEngine.fill(waiting(), listOf(before), placed + 30_000L))
        val closedBelow = m(placed - 10_000L, 103.0, 99.0, close = 99.8)
        assertNull(PaperEngine.fill(waiting(), listOf(closedBelow), placed + 30_000L).pendingUntil)
    }

    @Test fun `target first, before any touch - dropped, no made-up result`() {
        val out = PaperEngine.fill(waiting(), listOf(m(placed + minute, 110.5, 101.0), m(placed + 2 * minute, 101.0, 99.0)), placed + 3 * minute)
        assertTrue(out.unfilled)
        assertTrue(out.closedAt != null)
        assertNull(out.pnl)
        // A dropped entry is neither a position nor a lesson.
        val store = InMemoryFuturesStore().apply { savePosition(out) }
        assertTrue(store.positions().isEmpty())
        assertTrue(store.noteNeeded().isEmpty())
    }

    @Test fun `touch and target in the same minute - filled (the exit is judged later, conservatively)`() {
        val out = PaperEngine.fill(waiting(), listOf(m(placed + minute, 110.5, 99.5)), placed + 2 * minute)
        assertNull(out.pendingUntil)
        assertTrue(!out.unfilled)
    }

    @Test fun `short fills when a minute high reaches the limit`() {
        val out = PaperEngine.fill(waiting(Side.SHORT), listOf(m(placed + minute, 99.0, 97.0), m(placed + 2 * minute, 100.0, 98.0)), placed + 3 * minute)
        assertEquals(placed + 2 * minute, out.openedAt)
        assertNull(out.pendingUntil)
    }

    @Test fun `no touch within the wait - dropped when the time is up`() {
        val p = waiting()
        val out = PaperEngine.fill(p, listOf(m(placed + minute, 104.0, 101.0)), p.pendingUntil!!)
        assertTrue(out.unfilled)
    }

    @Test fun `a touch after the wait ran out does not count`() {
        val p = waiting()
        val late = m(p.pendingUntil!! + minute, 101.0, 99.0)
        assertTrue(PaperEngine.fill(p, listOf(late), p.pendingUntil!! + 2 * minute).unfilled)
    }

    @Test fun `no candles (network) - left waiting until the time is up`() {
        val p = waiting()
        assertEquals(p, PaperEngine.fill(p, emptyList(), placed + minute))
        assertTrue(PaperEngine.fill(p, emptyList(), p.pendingUntil!!).unfilled)
    }

    @Test fun `an open trade is not touched`() {
        val open = waiting().copy(pendingUntil = null)
        assertEquals(open, PaperEngine.fill(open, listOf(m(placed + minute, 120.0, 80.0)), placed + 2 * minute))
    }
}
