package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class TradingDayTest {
    @Test fun `dayResetsAtIstanbulMidnight`() {
        val before = Instant.parse("2026-11-26T20:59:59Z").toEpochMilli()
        val midnight = Instant.parse("2026-11-26T21:00:00Z").toEpochMilli()
        val after = Instant.parse("2026-11-26T21:01:00Z").toEpochMilli()
        assertEquals(LocalDate.of(2026, 11, 26), TradingDay.dayOf(before))
        assertEquals(LocalDate.of(2026, 11, 27), TradingDay.dayOf(midnight))
        assertEquals(LocalDate.of(2026, 11, 27), TradingDay.dayOf(after))
    }

    /** Set in app/build.gradle.kts: another test may move the trading day to this zone, and it must be the same everywhere. */
    @Test
    fun `tests run in one fixed zone on every computer`() {
        assertEquals("Europe/Istanbul", System.getProperty("user.timezone"))
    }
}
