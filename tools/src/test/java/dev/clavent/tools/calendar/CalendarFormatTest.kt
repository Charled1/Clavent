package dev.clavent.tools.calendar

import dev.clavent.tools.comms.EventChange
import dev.clavent.tools.comms.EventDraft
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class CalendarFormatTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    @Test fun all_day_event_has_no_time() {
        // All-day events are stored at UTC midnight.
        val begin = LocalDate.of(2026, 11, 20).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        assertEquals(
            "- 20 Kas (tüm gün): Doğum günü",
            formatEvents(listOf(CalEvent("Doğum günü", begin, begin + 86_400_000, true, null)), zone),
        )
    }

    @Test fun timed_event_shows_range_and_place() =
        assertEquals(
            "- 20 Kas 14:00–15:00: Diş hekimi @ Kadıköy",
            formatEvents(listOf(CalEvent("Diş hekimi", ms("2026-11-20T14:00"), ms("2026-11-20T15:00"), false, "Kadıköy")), zone),
        )

    @Test fun empty_list_says_none() = assertEquals("Bu aralıkta etkinlik yok.", formatEvents(emptyList(), zone))

    @Test fun range_clamped_to_31_days() = assertEquals(LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 1, 31), clampRange(LocalDate.of(2026, 1, 1), LocalDate.of(2026, 6, 1)))

    @Test fun reversed_range_swapped() = assertEquals(LocalDate.of(2026, 1, 1) to LocalDate.of(2026, 1, 5), clampRange(LocalDate.of(2026, 1, 5), LocalDate.of(2026, 1, 1)))

    @Test fun yesterdays_all_day_event_left_out() {
        val day = { d: Int -> LocalDate.of(2026, 11, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli() }
        val yesterday = CalEvent("Dün", day(13), day(14), true, null)
        val today = CalEvent("Bugün", day(14), day(15), true, null)
        val timed = CalEvent("Toplantı", ms("2026-11-14T10:00"), ms("2026-11-14T11:00"), false, null)
        assertEquals(
            listOf(
                "Bugün",
                "Toplantı",
            ),
            inRange(listOf(yesterday, today, timed), LocalDate.of(2026, 11, 14), LocalDate.of(2026, 11, 14)).map {
                it.title
            },
        )
    }
}

class CalendarEditLogicTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun ms(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    @Test fun event_lines_carry_the_event_id_for_edit_and_delete() =
        assertEquals(
            "- 20 Kas 14:00–15:00: Diş hekimi [event 42]",
            formatEvents(listOf(CalEvent("Diş hekimi", ms("2026-11-20T14:00"), ms("2026-11-20T15:00"), false, null, eventId = 42)), zone),
        )

    @Test fun moving_the_start_keeps_the_length() {
        val c =
            EventChange.of(
                old = EventDraft("Diş", ms("2026-11-20T14:00"), ms("2026-11-20T15:30"), false, zone.id),
                title = null,
                start = "2026-11-21 10:00",
                end = null,
                allDay = null,
                zone = zone,
            ).getOrThrow()
        assertEquals(ms("2026-11-21T10:00"), c.startMs)
        assertEquals(ms("2026-11-21T11:30"), c.endMs)
        assertEquals("Diş", c.title)
    }

    @Test fun a_new_title_only_keeps_the_times_and_an_end_before_start_is_refused() {
        val old = EventDraft("Diş", ms("2026-11-20T14:00"), ms("2026-11-20T15:00"), false, zone.id)
        val c = EventChange.of(old, "Dişçi", null, null, null, zone).getOrThrow()
        assertEquals(old.copy(title = "Dişçi"), c)
        assertEquals(true, EventChange.of(old, null, null, "2026-11-20 13:00", null, zone).isFailure)
    }
}
