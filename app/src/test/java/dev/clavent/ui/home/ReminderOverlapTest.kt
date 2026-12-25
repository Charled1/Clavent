package dev.clavent.ui.home

import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import dev.clavent.tools.calendar.CalEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZonedDateTime

class ReminderOverlapTest {
    private val now = ZonedDateTime.parse("2026-12-20T08:00:00+03:00")
    private val start = now.plusHours(1).toInstant().toEpochMilli()
    private val event = CalEvent("", start, start + 3600000, false, null)

    private fun task(time: String) = AgentTask(name = "", prompt = "", trigger = Trigger("daily", time), remindOnly = true)

    @Test fun firstFutureReminderDuringEventOnly() {
        val tasks = listOf(task("09:45"), task("09:00"), task("10:00"))
        assertEquals("09:00", reminderOverlap(listOf(event), tasks, now))
        assertEquals("09:45", reminderOverlap(listOf(event), tasks, now.plusHours(1)))
        assertNull(reminderOverlap(listOf(event), tasks, now.plusMinutes(106)))
        assertNull(reminderOverlap(listOf(event.copy(allDay = true)), tasks, now))
        assertNull(reminderOverlap(null, tasks, now))
    }
}
