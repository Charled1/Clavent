package dev.clavent.health

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

/** ADR-0045: the timeline shows readings, answered doses and file entries together, newest first. */
class FlowItemsTest {
    @Test
    fun `readings, doses and entries merge newest first`() {
        val m = Measurement(id = 1, metric = HealthMetric.PULSE, takenAt = 100, reading = Reading(66.0), source = "x")
        val med = Med(id = 7, kind = MedKind.SUPPLEMENT, name = "D3", dose = "1000 IU", frequency = MedFrequency.Daily, times = emptyList(), start = LocalDate.EPOCH)
        val dose = DoseLog(id = 2, medId = 7, dueAt = 150, status = DoseStatus.TAKEN, at = 300)
        val orphan = DoseLog(id = 3, medId = 99, dueAt = 150, status = DoseStatus.TAKEN, at = 250)
        val e = HealthEntry(id = 4, type = EntryType.COMPLAINT, at = 200, title = "Baş ağrısı")
        val items = FlowItem.merge(listOf(m), listOf(dose, orphan), listOf(med), listOf(e))
        assertEquals(listOf(300L, 200L, 100L), items.map { it.at })
        assertEquals(FlowItem.Dose(dose, med), items[0])
        assertEquals(FlowItem.Entry(e), items[1])
        assertEquals(FlowItem.Reading(m), items[2])
    }
}
