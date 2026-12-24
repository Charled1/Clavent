package dev.clavent.ui.settings

import dev.clavent.R
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportCentreLogicTest {
    @Test fun `only kinds with a real exporter are listed, in display order`() {
        assertEquals(
            listOf(ExportKind.BUDGET, ExportKind.DOCTOR, ExportKind.DIAGNOSTICS, ExportKind.BACKUP),
            availableExportKinds(),
        )
    }

    @Test fun `each kind names the format its real exporter produces`() {
        assertEquals(R.string.export_fmt_pdf, ExportKind.BUDGET.format)
        assertEquals(R.string.export_fmt_pdf, ExportKind.DOCTOR.format)
        assertEquals(R.string.export_fmt_text, ExportKind.DIAGNOSTICS.format)
        assertEquals(R.string.export_fmt_encrypted, ExportKind.BACKUP.format)
    }

    @Test fun `titles reuse the existing source names`() {
        assertEquals(R.string.nav_budget, ExportKind.BUDGET.title)
        assertEquals(R.string.health_doctor, ExportKind.DOCTOR.title)
        assertEquals(R.string.tab_diag, ExportKind.DIAGNOSTICS.title)
        assertEquals(R.string.backup_page_title, ExportKind.BACKUP.title)
    }

    @Test fun `export runs in display order regardless of tap order`() {
        assertEquals(
            listOf(ExportKind.BUDGET, ExportKind.DIAGNOSTICS, ExportKind.BACKUP),
            exportKindsInOrder(setOf(ExportKind.BACKUP, ExportKind.DIAGNOSTICS, ExportKind.BUDGET)),
        )
        assertEquals(emptyList<ExportKind>(), exportKindsInOrder(emptySet()))
    }

    @Test fun `only the backup needs the file picker, the rest share immediately`() {
        assertEquals(listOf(ExportKind.BACKUP), availableExportKinds().filter { it.needsFilePicker })
    }

    @Test fun `nothing selected means nothing to export`() {
        assertFalse(canExport(emptySet()))
        assertTrue(canExport(setOf(ExportKind.BUDGET)))
    }

    @Test fun `toggling adds and removes a kind`() {
        assertEquals(setOf(ExportKind.DOCTOR), toggleExportKind(emptySet(), ExportKind.DOCTOR))
        assertEquals(emptySet<ExportKind>(), toggleExportKind(setOf(ExportKind.DOCTOR), ExportKind.DOCTOR))
    }
}
