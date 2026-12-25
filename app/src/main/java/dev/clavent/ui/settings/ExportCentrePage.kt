package dev.clavent.ui.settings

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.backup.backupPage
import dev.clavent.budget.BudgetExport
import dev.clavent.budget.BudgetPdf
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyText
import dev.clavent.health.DoctorPdf
import dev.clavent.health.ui.readDoctorSheet
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.YearMonth
import java.time.ZoneId

/**
 * Settings → Export: the exports the app has, gathered in one place. The budget month PDF and the doctor summary PDF
 * are written off the main thread and shared, the diagnostics package is shared as text, and the encrypted backup opens
 * its usual password and file-picker flow below.
 */
@Composable
fun ExportCentrePage(app: ClaventApp) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selected by remember { mutableStateOf<Set<ExportKind>>(setOf(ExportKind.BUDGET)) }
    var busy by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var showBackup by remember { mutableStateOf(false) }
    val budgetDetail =
        remember { BudgetExport.monthLabel(YearMonth.now(), context.resources.configuration.locales[0]) }

    fun runExports() {
        if (busy || !canExport(selected)) return
        busy = true
        failed = false
        scope.launch {
            var ok = true
            for (kind in exportKindsInOrder(selected)) {
                if (kind.needsFilePicker) {
                    showBackup = true
                } else {
                    val exported =
                        when (kind) {
                            ExportKind.BUDGET -> exportBudgetPdf(context, app)
                            ExportKind.DOCTOR -> exportDoctorPdf(context, app)
                            ExportKind.DIAGNOSTICS -> exportDiagnosticsText(context)
                            ExportKind.BACKUP -> true
                        }
                    if (!exported) ok = false
                }
            }
            failed = !ok
            busy = false
        }
    }

    Column {
        ExportCentreContent(
            state = ExportCentreState(selected = selected, busy = busy, failed = failed),
            budgetDetail = budgetDetail,
            onToggle = { selected = toggleExportKind(selected, it) },
            onExport = ::runExports,
        )
        if (showBackup) PlainSection(stringResource(R.string.backup_page_title)) { backupPage() }
    }
}

/** The centre's display state: what is picked, whether an export runs, whether the last one failed. */
internal data class ExportCentreState(
    val selected: Set<ExportKind>,
    val busy: Boolean = false,
    val failed: Boolean = false,
)

/** What will go out, one switch per kind with its form, and the button that sends it. */
@Composable
internal fun ExportCentreContent(
    state: ExportCentreState,
    budgetDetail: String,
    onToggle: (ExportKind) -> Unit,
    onExport: () -> Unit,
) {
    val count = state.selected.size
    val kinds = availableExportKinds()
    Column {
        MoneyHeadline(if (count == 0) stringResource(R.string.exp_none) else pluralStringResource(R.plurals.exp_said, count, count))
        MoneyText(stringResource(R.string.exp_how), Modifier.padding(bottom = Space.sm))
        kinds.forEach { kind ->
            PlainSwitch(
                stringResource(kind.title),
                stringResource(R.string.exp_detail, exportKindDetail(kind, budgetDetail), stringResource(kind.format)),
                kind in state.selected,
                enabled = !state.busy,
                last = kind == kinds.last(),
            ) { onToggle(kind) }
        }
        if (state.failed) {
            Text(
                stringResource(R.string.export_failed),
                Modifier.padding(top = Space.sm),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.error,
            )
        }
        CpButton(
            if (count == 0) stringResource(R.string.export_cta_empty) else pluralStringResource(R.plurals.export_cta, count, count),
            onClick = onExport,
            modifier = Modifier.fillMaxWidth().padding(top = Space.lg),
            enabled = canExport(state.selected),
            busy = state.busy,
        )
    }
}

/** What one kind holds. */
@Composable
private fun exportKindDetail(
    kind: ExportKind,
    budgetDetail: String,
): String =
    when (kind) {
        ExportKind.BUDGET -> budgetDetail
        ExportKind.DOCTOR -> stringResource(R.string.export_doctor_detail)
        ExportKind.DIAGNOSTICS -> stringResource(R.string.diag_export_note)
        ExportKind.BACKUP -> stringResource(R.string.export_backup_detail)
    }

/** Writes this month's budget PDF off the main thread (the Budget screen's own export) and shares it. */
private suspend fun exportBudgetPdf(
    context: Context,
    app: ClaventApp,
): Boolean {
    val file =
        withContext(Dispatchers.IO) {
            runCatching {
                BudgetExport.write(
                    context,
                    app.budgetDesk.poolReader,
                    app.budgetStore::read,
                    { runCatching { app.budgetStore.recurring() }.getOrDefault(emptyList()) },
                    YearMonth.now(),
                )
            }.getOrNull()
        } ?: return false
    return runCatching { BudgetPdf.share(context, file) }.isSuccess
}

/** Builds the doctor summary and shares its PDF (the Health > Files "Doktora götür" export). */
private suspend fun exportDoctorPdf(
    context: Context,
    app: ClaventApp,
): Boolean {
    val file =
        withContext(Dispatchers.IO) {
            runCatching {
                val zone = ZoneId.systemDefault()
                DoctorPdf.write(context, readDoctorSheet(context, app, zone))
            }.getOrNull()
        } ?: return false
    return runCatching { DoctorPdf.share(context, file) }.isSuccess
}

/** Shares the diagnostics report as text (the Diagnostics page's own export button). */
private suspend fun exportDiagnosticsText(context: Context): Boolean {
    val report =
        withContext(Dispatchers.IO) {
            runCatching { buildReport(context) }.getOrNull()
        } ?: return false
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
    return runCatching { context.startActivity(Intent.createChooser(send, null)) }.isSuccess
}
