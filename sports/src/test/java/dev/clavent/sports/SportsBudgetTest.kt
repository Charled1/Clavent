package dev.clavent.sports

import dev.clavent.apivault.UsageSnapshot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Daily-budget pacing: the remaining vault budget spreads over the rest of the match. */
class SportsBudgetTest {
    private fun usage(
        count: Int = 0,
        limit: Int? = 20,
        credits: Int? = null,
    ) = UsageSnapshot(dailyCount = count, dailyLimit = limit, creditsRemaining = credits)

    @Test
    fun `remaining is the daily cap left, or the credits when they run lower`() {
        assertEquals(14, SportsBudget.remainingRequests(usage(count = 6)))
        assertEquals(3, SportsBudget.remainingRequests(usage(count = 6, credits = 3)))
        assertEquals(0, SportsBudget.remainingRequests(usage(count = 25)))
        assertEquals(0, SportsBudget.remainingRequests(usage(count = 0, credits = 0)))
    }

    @Test
    fun `no cap known means no remaining number (keyless source keeps today's cadence)`() {
        assertNull(SportsBudget.remainingRequests(null))
        assertNull(SportsBudget.remainingRequests(usage(limit = null, credits = null)))
        assertEquals(60_000L, SportsBudget.liveIntervalMs(null, 2 * 3_600_000L, 60_000L))
        assertEquals(120_000L, SportsBudget.liveIntervalMs(null, 2 * 3_600_000L, 120_000L))
    }

    @Test
    fun `interval spreads the usable requests over the horizon, floored at today's minute`() {
        // 12 left, 2 kept back: 10 usable over 2 hours of match -> one every 12 minutes.
        assertEquals(720_000L, SportsBudget.liveIntervalMs(12, 2 * 3_600_000L, 60_000L))
        assertEquals(720_000L, SportsBudget.liveIntervalMs(12, 2 * 3_600_000L, 120_000L))
        // A fat budget never polls faster than today.
        assertEquals(60_000L, SportsBudget.liveIntervalMs(500, 2 * 3_600_000L, 60_000L))
        // One usable request left: it is spent at the end of the horizon, not now.
        assertEquals(2 * 3_600_000L, SportsBudget.liveIntervalMs(3, 2 * 3_600_000L, 60_000L))
    }

    @Test
    fun `at or below the manual reserve automatic polling pauses (cache only)`() {
        assertNull(SportsBudget.liveIntervalMs(2, 2 * 3_600_000L, 60_000L))
        assertNull(SportsBudget.liveIntervalMs(1, 2 * 3_600_000L, 60_000L))
        assertNull(SportsBudget.liveIntervalMs(0, 2 * 3_600_000L, 60_000L))
        assertTrue(SportsBudget.paused(2))
        assertTrue(SportsBudget.paused(0))
    }

    @Test
    fun `a horizon already passed keeps today's cadence instead of dividing by zero`() {
        assertEquals(60_000L, SportsBudget.liveIntervalMs(10, 0L, 60_000L))
        assertEquals(120_000L, SportsBudget.liveIntervalMs(10, -5_000L, 120_000L))
    }
}
