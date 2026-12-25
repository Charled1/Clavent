package dev.clavent.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.backup.backupPage
import dev.clavent.diag.DiagLog
import dev.clavent.startup.StartupFailure
import dev.clavent.ui.theme.CpButton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Shown instead of the app when a Room database cannot open at startup (report §4.7): the broken
 * file is left exactly as it is; the user either restores a backup or exports diagnostics, then
 * restarts the app. Deliberately independent of every database-backed service.
 */
@Composable
fun startupRecoveryScreen(failure: StartupFailure) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var showBackup by remember { mutableStateOf(false) }
    var exporting by remember { mutableStateOf(false) }

    fun export() {
        if (exporting) return
        exporting = true
        // Reading the log waits for its writer to flush: never on the main thread (device ANR 2026-12-14).
        scope.launch {
            val report = withContext(Dispatchers.IO) { buildStartupReport(context, failure) }
            exporting = false
            val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
            runCatching { context.startActivity(Intent.createChooser(send, null)) }
        }
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.startup_db_failed_title), style = MaterialTheme.typography.titleLarge)
        Text(
            stringResource(R.string.startup_db_failed_body, failure.database),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(stringResource(R.string.startup_db_failed_hint), style = MaterialTheme.typography.bodySmall)
        CpButton(stringResource(R.string.startup_restore_backup), onClick = { showBackup = true })
        CpButton(stringResource(R.string.startup_export_diagnostics), onClick = ::export, enabled = !exporting, primary = false)
        if (showBackup) backupPage()
    }
}

/** The same text the Diagnostics screen shares, headed by which database failed and how. */
private fun buildStartupReport(
    context: Context,
    failure: StartupFailure,
): String =
    buildString {
        append(DiagLog.deviceSummary(context))
        appendLine("Database: ${failure.database} (${failure.errorClass})")
        appendLine("--- log ---")
        append(DiagLog.read().takeLast(DIAG_TAIL))
    }

private const val DIAG_TAIL = 40_000
