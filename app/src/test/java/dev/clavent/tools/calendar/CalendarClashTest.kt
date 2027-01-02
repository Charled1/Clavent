package dev.clavent.tools.calendar

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolContext
import dev.clavent.tools.comms.EventDraft
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class CalendarClashTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun ms(
        hour: Int,
        minute: Int = 0,
        day: Int = 8,
    ) = LocalDateTime.of(2027, 1, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun event(
        title: String,
        from: Long,
        to: Long,
        allDay: Boolean = false,
        open: Boolean = false,
    ) = CalEvent(title, from, to, allDay, "Kadıköy", 7, open)

    private fun draft(
        title: String = "Maç",
        start: String = "2027-01-08 20:00",
        allDay: Boolean = false,
    ) = EventDraft.parse(title, start, null, allDay, zone).getOrThrow()

    @Test fun `the same event is found again, so a second try writes nothing`() {
        val there = event("maç ", ms(20), ms(22))
        assertEquals(CalendarClash.Same(there), CalendarClash.of(draft(), listOf(there)))
        assertEquals("another hour is another event", CalendarClash.Free, CalendarClash.of(draft(), listOf(event("Maç", ms(17), ms(19)))))
    }

    @Test fun `a taken hour is a clash, a touching one and a whole day are not`() {
        assertEquals(CalendarClash.Busy(listOf(ms(20, 30)..ms(21))), CalendarClash.of(draft(), listOf(event("Yemek", ms(20, 30), ms(23)))))
        assertEquals(CalendarClash.Free, CalendarClash.of(draft(), listOf(event("Yemek", ms(19), ms(20)), event("Ders", ms(21), ms(22)))))
        assertEquals(CalendarClash.Free, CalendarClash.of(draft(), listOf(event("Doğum günü", ms(3), ms(3, day = 9), allDay = true))))
        assertEquals("declined or marked free", CalendarClash.Free, CalendarClash.of(draft(), listOf(event("Toplantı", ms(20), ms(21), open = true))))
    }

    @Test fun `overlapping events are one taken time`() {
        val busy = CalendarClash.busy(listOf(event("b", ms(11), ms(13)), event("a", ms(10), ms(12)), event("c", ms(15), ms(16))), ms(10, 30), ms(18))
        assertEquals(listOf(ms(10, 30)..ms(13), ms(15)..ms(16)), busy)
        assertEquals("2027-01-08 10:30 - 13:00; 2027-01-08 15:00 - 16:00", CalendarClash.words(busy, zone))
    }

    private fun free(
        events: List<CalEvent>?,
        from: String,
        to: String,
    ) = runBlocking {
        CalendarFreeTool({ zone }) { _, _ -> events }.execute(JsonObject(mapOf("from" to JsonPrimitive(from), "to" to JsonPrimitive(to))), NoAsk)
    }

    @Test fun `another area hears only when, never what, where or with whom`() {
        val said = free(listOf(event("Doktor randevusu", ms(20), ms(21))), "2027-01-08", "2027-01-08")
        assertEquals("BUSY: 2027-01-08 20:00 - 21:00. Free otherwise.", said.text)
        assertFalse("Doktor" in said.text || "Kadıköy" in said.text)
        assertEquals("FREE the whole time.", free(emptyList(), "2027-01-08 19:00", "2027-01-08 23:00").text)
    }

    @Test fun `no access is not the same as free, and bad dates are refused`() {
        assertEquals(Effect.NEEDS_USER, free(null, "2027-01-08", "2027-01-08").effect)
        assertEquals(Effect.FAILED, free(emptyList(), "yarın", "2027-01-08").effect)
        assertEquals(Effect.FAILED, free(emptyList(), "2027-01-08 20:00", "2027-01-08 19:00").effect)
        assertTrue("at most 31" in free(emptyList(), "2027-01-01", "2027-03-01").text)
    }
}

private object NoAsk : ToolContext {
    override suspend fun requestApproval(
        title: String,
        detail: String,
    ) = error("nothing here asks")
}
