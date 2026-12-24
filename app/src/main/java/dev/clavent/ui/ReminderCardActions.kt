package dev.clavent.ui

/** What can be done with one reminder card (Stitch 48): open its editor, run it now, delete it, switch it. */
data class ReminderCardActions(
    val onEdit: () -> Unit,
    val onRun: () -> Unit,
    val onDelete: () -> Unit,
    val onToggle: (Boolean) -> Unit,
)
