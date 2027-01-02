package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class TriggerTest {
    private val zone = ZoneOffset.UTC

    private fun ms(t: LocalDateTime) = t.toInstant(zone).toEpochMilli()

    private val day = LocalDateTime.of(2026, 11, 3, 0, 0)

    @Test fun `daily fires once after its time on the same day`() {
        val t = Trigger("daily", time = "08:00")
        assertFalse(t.isDue(day.withHour(7).withMinute(59), 0, zone))
        assertTrue(t.isDue(day.withHour(8).withMinute(0), 0, zone))
        assertFalse(t.isDue(day.withHour(8).withMinute(5), ms(day.withHour(8).withMinute(0)), zone))
        // Missed by more than an hour (phone was off): still fires once that day when the app comes back (O10).
        assertTrue(t.isDue(day.withHour(10), 0, zone))
        // ...and only once: it does not fire again after it ran.
        assertFalse(t.isDue(day.withHour(12), ms(day.withHour(10)), zone))
        assertFalse(t.isDue(day.plusDays(1).withHour(7).withMinute(59), ms(day.withHour(10)), zone))
        assertTrue(t.isDue(day.plusDays(1).withHour(8).withMinute(1), ms(day.withHour(10)), zone))
    }

    @Test fun `interval respects the gap`() {
        val t = Trigger("interval", minutes = 30)
        val last = day.withHour(9)
        assertFalse(t.isDue(last.plusMinutes(29), ms(last), zone))
        assertTrue(t.isDue(last.plusMinutes(30), ms(last), zone))
        assertTrue(t.isDue(last, 0, zone))
    }

    @Test fun `validation`() {
        assertNull(Trigger("daily", time = "23:59").validate())
        assertTrue(Trigger("daily", time = "24:00").validate() != null)
        assertTrue(Trigger("interval", minutes = 2).validate() != null)
        assertTrue(Trigger("notification").validate() != null)
        assertNull(Trigger("notification", contains = "fatura").validate())
        assertTrue(Trigger("weekly").validate() != null)
    }

    @Test fun `store round trip`() {
        val dir = createTempDir()
        val s = TaskStore(dir)
        val t = AgentTask(name = "x", prompt = "y", trigger = Trigger("manual"))
        s.upsert(t)
        s.update(t.id) { it.copy(lastOk = true) }
        assertEquals(true, TaskStore(dir).all().single().lastOk)
        assertTrue(s.delete(t.id))
        assertTrue(s.all().isEmpty())
    }

    @Test fun aPlanMadeAfterItsHourWaitsForItsNextDay() {
        val dir = java.nio.file.Files.createTempDirectory("plan").toFile()
        val zone = java.time.ZoneId.of("Europe/Istanbul")
        var clock = java.time.LocalDateTime.of(2026, 12, 31, 14, 0)
        val store = TaskStore(dir) { clock.atZone(zone).toInstant() }

        fun due() = store.all().single().let { Schedule.dueNow(it, clock, false, zone) }
        store.upsert(AgentTask(id = "a", name = "News", prompt = "x", trigger = Trigger("daily", time = "08:00")))
        assertFalse(due())
        clock = java.time.LocalDateTime.of(2027, 1, 1, 8, 0)
        assertTrue(due())
        // Late is still better than never for a plan that was already on.
        clock = clock.plusHours(3)
        assertTrue(due())
        // Off and on again after the hour: the user did not ask for a run now.
        store.update("a") { it.copy(enabled = false) }
        store.update("a") { it.copy(enabled = true) }
        assertFalse(due())
        // The same minute counts.
        store.update("a") { it.copy(trigger = Trigger("daily", time = "11:00")) }
        assertTrue(due())
        dir.deleteRecursively()
    }
}
