package dev.clavent.ui.settings

import androidx.annotation.StringRes
import dev.clavent.R

/**
 * The export centre's kinds (Stitch 35): only sources that already have a real exporter in the app —
 * the budget month PDF, the doctor summary PDF, the diagnostics text package and the encrypted backup.
 * Mockup sources without an exporter (chats, memory, automations, calendar tasks, futures trades,
 * audit log) are deliberately absent: a card with no real export behind it would be a fake button.
 */
enum class ExportKind(
    @StringRes val title: Int,
    @StringRes val format: Int,
    /** True when the export goes through the system file picker (backup); the rest open a share sheet. */
    val needsFilePicker: Boolean,
) {
    BUDGET(R.string.nav_budget, R.string.export_fmt_pdf, needsFilePicker = false),
    DOCTOR(R.string.health_doctor, R.string.export_fmt_pdf, needsFilePicker = false),
    DIAGNOSTICS(R.string.tab_diag, R.string.export_fmt_text, needsFilePicker = false),
    BACKUP(R.string.backup_page_title, R.string.export_fmt_encrypted, needsFilePicker = true),
}

/** Every kind the centre offers, in display order. */
fun availableExportKinds(): List<ExportKind> = ExportKind.entries.toList()

/** The selected kinds in display order, whatever order they were tapped in. */
fun exportKindsInOrder(selected: Set<ExportKind>): List<ExportKind> = ExportKind.entries.filter { it in selected }

/** Whether the export button has anything to do. */
fun canExport(selected: Set<ExportKind>): Boolean = selected.isNotEmpty()

/** Adds [kind] to the selection, or removes it when already selected. */
fun toggleExportKind(
    selected: Set<ExportKind>,
    kind: ExportKind,
): Set<ExportKind> = if (kind in selected) selected - kind else selected + kind
