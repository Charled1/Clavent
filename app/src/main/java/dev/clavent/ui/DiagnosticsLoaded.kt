package dev.clavent.ui

import android.content.Context
import dev.clavent.diag.DiagLog
import dev.clavent.ui.settings.DiagLine
import dev.clavent.ui.settings.buildReport
import dev.clavent.ui.settings.parseDiagLine

/** The report text and the last parsed log lines, read together off the main thread. */
internal data class DiagnosticsLoaded(
    val report: String,
    val logLines: List<DiagLine>,
)

internal fun loadDiagnostics(context: Context): DiagnosticsLoaded =
    DiagnosticsLoaded(
        report = buildReport(context),
        logLines = DiagLog.read().lines().takeLast(DIAG_LOG_LINES_SHOWN).mapNotNull(::parseDiagLine),
    )

/** How many of the newest log lines the Diagnostics log card shows. */
internal const val DIAG_LOG_LINES_SHOWN = 12
