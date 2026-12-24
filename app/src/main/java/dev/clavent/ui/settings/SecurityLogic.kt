package dev.clavent.ui.settings

import dev.clavent.ClaventApp
import dev.clavent.policy.WorkMode

/** Pure approval-mode and quiet-window arithmetic for the security page. */
private const val MINUTE_MS = 60_000L

/** Which segment is showing: ask = 0, autonomous = 1, full approval = 2 (autonomous + the full override). */
internal fun approvalModeIndex(
    mode: WorkMode,
    full: Boolean,
): Int =
    when {
        mode == WorkMode.AUTONOMOUS && full -> 2
        mode == WorkMode.AUTONOMOUS -> 1
        else -> 0
    }

/** Applies a segmented pick through the same entry points the chat chips use (app.setWorkMode clears full on ask). */
internal fun applyApprovalMode(
    app: ClaventApp,
    index: Int,
) {
    when (index) {
        0 -> app.setWorkMode(WorkMode.ASK)
        1 -> {
            app.setWorkMode(WorkMode.AUTONOMOUS)
            app.approvals.setFull(false)
        }
        else -> {
            app.setWorkMode(WorkMode.AUTONOMOUS)
            app.approvals.setFull(true)
        }
    }
}

/** Whole minutes left in the quiet window, rounded up (7 dk kaldı while 6:xx remains). */
internal fun quietLeftMinutes(remainingMs: Long): Int {
    val minutes = (remainingMs + MINUTE_MS - 1) / MINUTE_MS
    return minutes.toInt().coerceAtLeast(0)
}
