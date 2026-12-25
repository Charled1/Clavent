package dev.clavent.tools.system

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class UsageSummaryTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val now = ZonedDateTime.of(2026, 12, 5, 21, 30, 0, 0, zone)

    private fun at(
        h: Int,
        d: Int = 5,
    ) = ZonedDateTime.of(2026, 12, d, h, 0, 0, 0, zone).toInstant().toEpochMilli()

    @Test
    fun `today runs from local midnight to now`() {
        assertEquals(at(0) to now.toInstant().toEpochMilli(), UsageSummary.range("today", now))
    }

    @Test
    fun `yesterday is the whole previous day`() {
        assertEquals(at(0, 4) to at(0), UsageSummary.range("yesterday", now))
    }

    @Test
    fun `week is the last seven days up to now`() {
        val start = ZonedDateTime.of(2026, 11, 29, 0, 0, 0, 0, zone).toInstant().toEpochMilli()
        assertEquals(start to now.toInstant().toEpochMilli(), UsageSummary.range("week", now))
    }

    @Test
    fun `apps sorted by time, unused dropped, total and limit`() {
        val rows =
            listOf(
                UsageSummary.Row("com.whatsapp", "WhatsApp", 45 * 60_000L, at(21)),
                UsageSummary.Row("com.idle", "Idle", 0L, at(9)),
                UsageSummary.Row("com.google.android.youtube", "YouTube", 90 * 60_000L, at(20)),
                UsageSummary.Row("com.spotify.music", "Spotify", 30_000L, at(8)),
            )
        val text = UsageSummary.render(rows, "today", limit = 2, zone = zone)
        assertTrue(text, text.startsWith("Screen time today: 2 h 15 min across 3 apps"))
        val youtube = text.indexOf("YouTube")
        val whatsapp = text.indexOf("WhatsApp")
        assertTrue(youtube in 0 until whatsapp)
        assertTrue(text.contains("1 h 30 min"))
        assertTrue(text.contains("last 20:00"))
        assertFalse(text.contains("Idle"))
        assertFalse(text.contains("Spotify"))
        assertTrue(text.contains("(1 more)"))
    }

    @Test
    fun `nothing used says so`() {
        assertEquals("No app was in the foreground today.", UsageSummary.render(emptyList(), "today", 10, zone))
    }
}
