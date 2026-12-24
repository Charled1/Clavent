package dev.clavent.automation

import dev.clavent.automation.R
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** E4: weekly trigger and "run only while Clavent is idle" (spec 2026-11-28-task-editor-design, "Model"). */
class WeeklyIdleTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    // 2026-11-30 is a Monday.
    private fun mon(
        h: Int,
        m: Int = 0,
    ) = LocalDateTime.of(2026, 11, 30, h, m)

    private fun ms(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()

    private val monWed = Trigger("weekly", time = "08:00", days = listOf(1, 3))

    @Test
    fun `weekly is due on a listed day after its time, once`() {
        assertTrue(monWed.isDue(mon(8), 0, zone))
        assertTrue(monWed.isDue(mon(23), ms(mon(7, 59).minusDays(5)), zone))
        assertFalse(monWed.isDue(mon(7, 59), 0, zone))
        assertFalse(monWed.isDue(mon(9), ms(mon(8)), zone))
        assertFalse(monWed.isDue(mon(9).plusDays(1), 0, zone))
        assertTrue(monWed.isDue(mon(9).plusDays(2), ms(mon(8)), zone))
    }

    @Test
    fun `weekly needs a day and a time`() {
        assertEquals(R.string.trigger_bad_days, Trigger("weekly", time = "08:00", days = emptyList()).problem())
        assertEquals(R.string.trigger_bad_days, Trigger("weekly", time = "08:00", days = listOf(8)).problem())
        assertEquals(R.string.trigger_bad_time, Trigger("weekly", time = "8", days = listOf(1)).problem())
        assertNull(monWed.problem())
        assertTrue(Trigger("weekly", time = "08:00").validate()!!.contains("days"))
    }

    @Test
    fun `weekly reads its days in order`() {
        val fake: (Int, List<Any>) -> String = { id, a -> "$id$a" }
        val en = Trigger("weekly", time = "08:00", days = listOf(3, 1)).describe(Locale.ENGLISH, fake)
        assertEquals("${R.string.trigger_weekly}[Mon, Wed, 08:00]", en)
    }

    @Test
    fun `an idle-only task waits while the chat is busy`() {
        val t = AgentTask(name = "n", prompt = "p", trigger = Trigger("daily", time = "08:00"), idleOnly = true)
        assertFalse(Schedule.shouldStart(t, mon(9), chatBusy = true, zone = zone))
        assertTrue(Schedule.shouldStart(t, mon(9), chatBusy = false, zone = zone))
        assertTrue(Schedule.shouldStart(t.copy(idleOnly = false), mon(9), chatBusy = true, zone = zone))
        assertFalse(Schedule.shouldStart(t.copy(enabled = false), mon(9), chatBusy = false, zone = zone))
        assertFalse(Schedule.shouldStart(t, mon(7), chatBusy = false, zone = zone))
    }

    @Test
    fun `records written before E4 read with defaults`() {
        val t = Json { ignoreUnknownKeys = true }.decodeFromString<AgentTask>("""{"id":"a","name":"n","prompt":"p","trigger":{"type":"daily","time":"08:00"}}""")
        assertFalse(t.idleOnly)
        assertNull(t.trigger.days)
    }

    @Test
    fun `interval choices keep a custom value`() {
        assertEquals(listOf(15, 30, 60, 120, 360, 720), Schedule.intervalChoices(60))
        assertEquals(listOf(15, 30, 45, 60, 120, 360, 720), Schedule.intervalChoices(45))
        assertEquals(listOf(15, 30, 60, 120, 360, 720), Schedule.intervalChoices(null))
    }
}
