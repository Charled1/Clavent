package dev.clavent.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** ADR-0045 slice 2: which dose reminders show now, and when the alarm wakes next. */
class MedRemindersTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    private val d3 =
        Med(
            id = 1,
            kind = MedKind.SUPPLEMENT,
            name = "D3",
            dose = "1000 IU",
            frequency = MedFrequency.Daily,
            times = listOf(LocalTime.of(9, 0), LocalTime.of(21, 0)),
            start = LocalDate.parse("2026-12-01"),
        )

    @Test
    fun `a dose shows from its time until it is answered or two hours pass`() {
        assertEquals(emptyList<DoseKey>(), MedReminders.showing(listOf(d3), emptyList(), emptyMap(), at("2026-12-05T08:59"), zone))
        assertEquals(listOf(DoseKey(1, at("2026-12-05T09:00"))), MedReminders.showing(listOf(d3), emptyList(), emptyMap(), at("2026-12-05T09:30"), zone))
        val taken = listOf(DoseLog(medId = 1, dueAt = at("2026-12-05T09:00"), status = DoseStatus.TAKEN, at = at("2026-12-05T09:10")))
        assertEquals(emptyList<DoseKey>(), MedReminders.showing(listOf(d3), taken, emptyMap(), at("2026-12-05T09:30"), zone))
        assertEquals(emptyList<DoseKey>(), MedReminders.showing(listOf(d3), emptyList(), emptyMap(), at("2026-12-05T11:01"), zone))
    }

    @Test
    fun `a snoozed dose hides until the snooze ends`() {
        val key = DoseKey(1, at("2026-12-05T09:00"))
        val snoozed = mapOf(key to at("2026-12-05T09:40"))
        assertEquals(emptyList<DoseKey>(), MedReminders.showing(listOf(d3), emptyList(), snoozed, at("2026-12-05T09:20"), zone))
        assertEquals(listOf(key), MedReminders.showing(listOf(d3), emptyList(), snoozed, at("2026-12-05T09:40"), zone))
    }

    @Test
    fun `the alarm wakes at the next dose, snooze end or missed cutoff, whichever is first`() {
        // Nothing showing: the next dose.
        assertEquals(at("2026-12-05T09:00"), MedReminders.nextWake(listOf(d3), emptyList(), emptyMap(), at("2026-12-05T08:00"), zone))
        // 09:00 showing: it must leave the shade at 11:00, before the 21:00 dose.
        assertEquals(at("2026-12-05T11:00") + 1, MedReminders.nextWake(listOf(d3), emptyList(), emptyMap(), at("2026-12-05T09:30"), zone))
        // Snoozed to 09:40: wake then.
        val snoozed = mapOf(DoseKey(1, at("2026-12-05T09:00")) to at("2026-12-05T09:40"))
        assertEquals(at("2026-12-05T09:40"), MedReminders.nextWake(listOf(d3), emptyList(), snoozed, at("2026-12-05T09:20"), zone))
        // An ended medicine never wakes.
        assertNull(MedReminders.nextWake(listOf(d3.copy(end = LocalDate.parse("2026-12-04"))), emptyList(), emptyMap(), at("2026-12-05T08:00"), zone))
    }

    @Test
    fun `old snoozes are dropped`() {
        val old = DoseKey(1, at("2026-12-04T09:00"))
        val live = DoseKey(1, at("2026-12-05T09:00"))
        val kept = MedReminders.prune(mapOf(old to at("2026-12-04T09:30"), live to at("2026-12-05T09:40")), at("2026-12-05T09:20"))
        assertEquals(setOf(live), kept.keys)
    }
}
