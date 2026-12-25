package dev.clavent.tools.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class CommsLogicTest {
    private val sms =
        listOf(
            SmsRow(1, "+905551112233", "Kargonuz yola çıktı", 1_000, SmsBox.INBOX, read = true),
            SmsRow(2, "GARANTI", "Doğrulama kodunuz 482913", 3_000, SmsBox.INBOX, read = false),
            SmsRow(3, "+905551112233", "Tamam geliyorum", 2_000, SmsBox.SENT, read = true),
        )

    @Test fun smsFilterByWordsSenderBoxAndTimeNewestFirst() {
        assertEquals(listOf(2L), filterSms(sms, query = "dogrulama", from = null, box = null, sinceMs = 0, limit = 10).map { it.id })
        assertEquals(listOf(3L, 1L), filterSms(sms, null, from = "5551112233", box = null, sinceMs = 0, limit = 10).map { it.id })
        assertEquals(listOf(2L, 1L), filterSms(sms, null, null, SmsBox.INBOX, 0, 10).map { it.id })
        assertEquals(listOf(2L), filterSms(sms, null, null, null, 2_500, 10).map { it.id })
    }

    @Test fun callTypesHaveNames() {
        assertEquals("missed", callType(3))
        assertEquals("incoming", callType(1))
        assertEquals("outgoing", callType(2))
        assertEquals("rejected", callType(5))
        assertEquals("other", callType(99))
    }

    @Test fun eventDraftDefaultsToOneHourAndRejectsAnEndBeforeStart() {
        val d = EventDraft.parse("Diş hekimi", "2026-12-10 14:30", null, allDay = false, zone = ZoneOffset.UTC).getOrThrow()
        assertEquals(LocalDateTime.of(2026, 12, 10, 14, 30).toEpochSecond(ZoneOffset.UTC) * 1000, d.startMs)
        assertEquals(d.startMs + 3_600_000, d.endMs)
        assertTrue(EventDraft.parse("x", "2026-12-10 14:30", "2026-12-10 14:00", false, ZoneOffset.UTC).isFailure)
        assertTrue(EventDraft.parse(" ", "2026-12-10 14:30", null, false, ZoneOffset.UTC).isFailure)
    }

    @Test fun allDayEventsUseUtcMidnights() {
        val d = EventDraft.parse("Bayram", "2026-12-10", null, allDay = true, zone = ZoneId.of("Europe/Istanbul")).getOrThrow()
        assertEquals(LocalDateTime.of(2026, 12, 10, 0, 0).toEpochSecond(ZoneOffset.UTC) * 1000, d.startMs)
        assertEquals(d.startMs + 86_400_000, d.endMs)
        assertEquals("UTC", d.timeZone)
    }

    @Test fun onlyListedPermissionsMayBeAsked() {
        assertNull(PermissionGate.refusal(listOf("android.permission.READ_SMS")))
        assertTrue(PermissionGate.refusal(listOf("android.permission.SEND_SMS")) != null)
    }
}
