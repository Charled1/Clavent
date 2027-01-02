package dev.clavent.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** ADR-0045 slice 2: medicine and supplement schedules, dose states and adherence. */
class MedCoreTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun at(
        d: Int,
        h: Int,
        m: Int = 0,
    ) = LocalDateTime.of(2026, 12, d, h, m).atZone(zone).toInstant().toEpochMilli()

    private val ramipril =
        Med(
            id = 1,
            kind = MedKind.MEDICINE,
            name = "Ramipril",
            dose = "5 mg",
            frequency = MedFrequency.Daily,
            times = listOf(LocalTime.of(9, 15)),
            start = LocalDate.of(2026, 12, 1),
        )

    // 2026-12-06 is a Sunday.
    private val d3 =
        Med(
            id = 2,
            kind = MedKind.SUPPLEMENT,
            name = "D3",
            dose = "50 000 IU",
            frequency = MedFrequency.Days(setOf(DayOfWeek.SUNDAY)),
            times = listOf(LocalTime.of(10, 0)),
            start = LocalDate.of(2026, 12, 1),
            end = LocalDate.of(2027, 1, 26),
        )

    @Test fun scheduleTextRoundTrips() {
        assertEquals(MedFrequency.Daily, MedFrequency.parse("daily").getOrThrow())
        assertEquals(MedFrequency.Days(setOf(DayOfWeek.MONDAY, DayOfWeek.THURSDAY)), MedFrequency.parse("days:mon,thu").getOrThrow())
        assertEquals(MedFrequency.EveryNDays(3), MedFrequency.parse("every:3").getOrThrow())
        assertTrue(MedFrequency.parse("sometimes").isFailure)
        assertTrue(MedFrequency.parse("every:0").isFailure)
        listOf("daily", "days:mon,thu", "every:3").forEach { assertEquals(it, MedFrequency.parse(it).getOrThrow().text()) }
        assertEquals(listOf(LocalTime.of(9, 15), LocalTime.of(21, 0)), MedFrequency.times("21:00, 09:15").getOrThrow())
        assertTrue(MedFrequency.times("25:00").isFailure)
    }

    @Test fun dosesFallOnTheirDaysBetweenStartAndEnd() {
        assertEquals(listOf(at(5, 9, 15), at(6, 9, 15)), MedSchedule.dues(ramipril, at(5, 0), at(7, 0), zone))
        assertEquals(listOf(at(6, 10)), MedSchedule.dues(d3, at(1, 0), at(12, 0), zone))
        val every3 = ramipril.copy(frequency = MedFrequency.EveryNDays(3))
        assertEquals(listOf(at(1, 9, 15), at(4, 9, 15), at(7, 9, 15)), MedSchedule.dues(every3, at(1, 0), at(8, 0), zone))
        assertEquals(emptyList<Long>(), MedSchedule.dues(ramipril.copy(start = LocalDate.of(2026, 12, 10)), at(5, 0), at(7, 0), zone))
        assertEquals(
            emptyList<Long>(),
            MedSchedule.dues(d3, LocalDateTime.of(2027, 2, 1, 0, 0).atZone(zone).toInstant().toEpochMilli(), LocalDateTime.of(2027, 2, 9, 0, 0).atZone(zone).toInstant().toEpochMilli(), zone),
        )
    }

    @Test fun theNextDoseIsTheEarliestUpcomingOne() {
        val next = MedSchedule.next(listOf(ramipril, d3), at(5, 14), zone)!!
        assertEquals(1L, next.first.id)
        assertEquals(at(6, 9, 15), next.second)
        assertNull(MedSchedule.next(listOf(ramipril.copy(end = LocalDate.of(2026, 12, 4))), at(5, 14), zone))
    }

    @Test fun aDoseIsTakenSkippedMissedAfterTwoHoursOrStillDue() {
        val due = at(5, 9, 15)
        val logs = listOf(DoseLog(medId = 1, dueAt = due, status = DoseStatus.TAKEN, at = at(5, 9, 20)))
        assertEquals(DoseState.TAKEN, MedSchedule.state(1, due, logs, at(5, 14)))
        assertEquals(DoseState.SKIPPED, MedSchedule.state(1, due, listOf(logs[0].copy(status = DoseStatus.SKIPPED)), at(5, 14)))
        assertEquals(DoseState.DUE, MedSchedule.state(1, due, emptyList(), at(5, 11, 14)))
        assertEquals(DoseState.MISSED, MedSchedule.state(1, due, emptyList(), at(5, 11, 16)))
        assertEquals(DoseState.UPCOMING, MedSchedule.state(1, due, emptyList(), at(5, 9)))
    }

    @Test fun adherenceCountsTakenAmongPastDoses() {
        val logs =
            listOf(1, 2, 3).map { d -> DoseLog(medId = 1, dueAt = at(d, 9, 15), status = DoseStatus.TAKEN, at = at(d, 9, 30)) } +
                DoseLog(medId = 1, dueAt = at(4, 9, 15), status = DoseStatus.SKIPPED, at = at(4, 9, 30))
        // Dec 1-5 at 09:15 are past at Dec 5 14:00: 3 taken of 5.
        assertEquals(60, MedSchedule.adherence(ramipril, logs, at(1, 0), at(5, 14), zone))
        assertNull(MedSchedule.adherence(ramipril, logs, at(5, 10), at(5, 11), zone))
        // At 10:00 today's dose is due since 09:15 and still waits: 3 taken of 4, not of 5.
        assertEquals(75, MedSchedule.adherence(ramipril, logs, at(1, 0), at(5, 10), zone))
    }
}
