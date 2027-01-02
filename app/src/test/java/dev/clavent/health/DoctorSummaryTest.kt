package dev.clavent.health

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/** ADR-0045 slice 4: "Doktora götür" gathers the last three months, numbers and the user's own words only. */
class DoctorSummaryTest {
    private val zone = ZoneId.of("Europe/Istanbul")

    private fun at(s: String) = LocalDateTime.parse(s).atZone(zone).toInstant().toEpochMilli()

    private val now = at("2026-12-05T10:00")

    @Test
    fun `the summary covers three months of tracked readings, medicines, labs and the file`() =
        runBlocking {
            val repo = InMemoryHealthRepo()
            val book = InMemoryHealthBook()
            val prefs = MemoryHealthPrefs().apply { setTracked(HealthMetric.GLUCOSE, false) }
            repo.upsert(Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = at("2026-12-01T08:00"), reading = Reading(130.0, 80.0), source = "manual"))
            repo.upsert(Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = at("2026-12-03T08:00"), reading = Reading(120.0, 76.0), source = "manual"))
            repo.upsert(Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = at("2026-08-01T08:00"), reading = Reading(180.0, 100.0), source = "old"))
            repo.upsert(Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = at("2026-12-04T08:00"), reading = Reading(160.0, 99.0), source = "FitCloud"))
            repo.upsert(Measurement(metric = HealthMetric.GLUCOSE, takenAt = at("2026-12-02T08:00"), reading = Reading(99.0), source = "x"))
            book.saveMed(Med(kind = MedKind.MEDICINE, name = "Ramipril", dose = "5 mg", frequency = MedFrequency.Daily, times = listOf(LocalTime.of(9, 0)), start = LocalDate.parse("2026-12-04")))
            val medId = book.meds().single().id
            book.logDose(DoseLog(medId = medId, dueAt = at("2026-12-04T09:00"), status = DoseStatus.TAKEN, at = at("2026-12-04T09:05")))
            book.saveLabs(listOf(LabParse.result(LabRow("Glukoz", "104", "mg/dL", "70-100", false), at("2026-11-12T12:00"), "lab")))
            book.saveEntry(HealthEntry(type = EntryType.COMPLAINT, at = at("2026-11-20T12:00"), title = "Baş ağrısı"))
            book.saveEntry(HealthEntry(type = EntryType.STRESS, at = at("2026-11-21T12:00"), title = "", score = 6))

            val s = DoctorSummary.build(repo, book, prefs, now, zone)

            assertEquals(LocalDate.parse("2026-09-05"), s.from)
            val bp = s.metrics.single()
            assertEquals(HealthMetric.BLOOD_PRESSURE, bp.metric)
            assertEquals(2, bp.count)
            assertEquals(Reading(125.0, 78.0), bp.average)
            // The watch's pressure is only counted.
            assertEquals(1, s.watchPressures)
            assertEquals(Reading(120.0, 76.0), bp.latest.reading)
            assertEquals("Ramipril", s.meds.single().med.name)
            // The 5th's dose, an hour late, still waits for its answer and counts neither way.
            assertEquals(100, s.meds.single().adherence)
            val evening = DoctorSummary.build(repo, book, prefs, at("2026-12-05T23:30"), zone)
            assertEquals("unanswered by night, it was missed", 50, evening.meds.single().adherence)
            assertEquals("Glukoz", s.labs.single().test)
            assertEquals(listOf("Baş ağrısı"), s.complaints.map { it.title })
            assertTrue(s.reports.isEmpty() && s.notes.isEmpty())
        }
}
