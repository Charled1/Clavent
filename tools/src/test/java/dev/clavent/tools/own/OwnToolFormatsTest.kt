package dev.clavent.tools.own

import dev.clavent.tools.calendar.CalEvent
import dev.clavent.tools.calendar.formatEvents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/** The forms shown to the night's writer must be what the phone tools really answer. */
class OwnToolFormatsTest {
    @Test fun `every form belongs to a tool on the reading list`() {
        assertTrue((OwnToolFormats.ANSWERS.keys - OwnToolRules.READS).isEmpty())
    }

    @Test fun `the calendar's form is the calendar tool's own`() {
        val zone = ZoneId.of("Europe/Istanbul")

        fun ms(
            day: Int,
            hour: Int,
            z: ZoneId = zone,
        ) = LocalDateTime.of(2026, 12, day, hour, 0).atZone(z).toInstant().toEpochMilli()
        val events =
            listOf(
                CalEvent("Diş hekimi", ms(24, 10), ms(24, 11), false, "Merkez", 7),
                CalEvent("Tatil", ms(25, 0, ZoneOffset.UTC), ms(26, 0, ZoneOffset.UTC), true, null, 8),
            )
        assertEquals(OwnToolFormats.ANSWERS["calendar_events"], formatEvents(events, zone))
    }
}
