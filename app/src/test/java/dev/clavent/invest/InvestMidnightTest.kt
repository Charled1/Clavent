package dev.clavent.invest

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

/** Open investment screens redraw when the day changes (stale flags, notes hidden "until tomorrow"). */
class InvestMidnightTest {
    @Test fun `the wait ends just after midnight`() {
        assertEquals(60_000L + 1_000L, millisToNextDay(LocalDateTime.parse("2026-11-29T23:59")))
        assertEquals(24 * 3_600_000L + 1_000L, millisToNextDay(LocalDateTime.parse("2026-11-29T00:00")))
    }
}
