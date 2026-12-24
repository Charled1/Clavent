package dev.clavent.health.ui

import dev.clavent.R
import dev.clavent.health.EntryType
import org.junit.Assert.assertEquals
import org.junit.Test

/** Orion t2: a stress check showed up on Akış labelled "Doktor notları". Every entry type names its own kind. */
class FlowLabelTest {
    @Test
    fun `each entry type has its own label`() {
        assertEquals(R.string.health_folder_complaints, entryKindRes(EntryType.COMPLAINT))
        assertEquals(R.string.health_folder_reports, entryKindRes(EntryType.REPORT))
        assertEquals(R.string.health_folder_notes, entryKindRes(EntryType.DOCTOR_NOTE))
        assertEquals(R.string.health_stress_title, entryKindRes(EntryType.STRESS))
    }
}
