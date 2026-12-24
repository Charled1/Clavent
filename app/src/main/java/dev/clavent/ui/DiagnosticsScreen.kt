package dev.clavent.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.WakeSummaries
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.diag.DiagLog
import dev.clavent.selfadb.SelfAdbLink
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.ui.settings.AgentPerformanceSection
import dev.clavent.ui.settings.DiagFold
import dev.clavent.ui.settings.DiagLayer
import dev.clavent.ui.settings.DiagLine
import dev.clavent.ui.settings.DiagLogLineView
import dev.clavent.ui.settings.DiagPillTone
import dev.clavent.ui.settings.EngineSaid
import dev.clavent.ui.settings.EngineStand
import dev.clavent.ui.settings.LayersSection
import dev.clavent.ui.settings.NanoPanel
import dev.clavent.ui.settings.PerfBaselineSection
import dev.clavent.ui.settings.RepairEngineButton
import dev.clavent.ui.settings.ScreenCountersSection
import dev.clavent.ui.settings.WakeCountersBlock
import dev.clavent.ui.settings.backendIncludesSelfAdb
import dev.clavent.ui.settings.crashTimes
import dev.clavent.ui.settings.engineCrashLoopPanel
import dev.clavent.ui.settings.onOffLayerStatus
import dev.clavent.ui.settings.rememberHealthInputs
import dev.clavent.ui.settings.selfAdbLayerStatus
import dev.clavent.ui.settings.shizukuLayerStatus
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.PageScaffold
import dev.clavent.ui.theme.Space
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val REPORT_CHUNK_LINES = 25

/**
 * Diagnostics: how the engine is, how the work went and what is missing on the way to the phone, each said in a sentence;
 * the counters, the log and the whole report stay closed until they are asked for.
 */
@Composable
fun DiagnosticsScreen() {
    val context = LocalContext.current
    val app = context.applicationContext as? ClaventApp
    var refresh by remember { mutableIntStateOf(0) }
    // Reading the log waits for its writer to flush: never on the main thread (device ANR 2026-12-14).
    val loaded by produceState<DiagnosticsLoaded?>(null, refresh) {
        value = withContext(Dispatchers.IO) { loadDiagnostics(context) }
    }
    val report = loaded?.report.orEmpty()
    val resumed = rememberResumeCount()

    PageScaffold {
        if (app != null) {
            EngineNow(app) { refresh++ }
            AgentPerformanceSection(app, refresh)
            Layers(app, resumed)
        }
        ReportSection(
            report.isNotEmpty(),
            onCopy = {
                val clipboard = context.getSystemService(ClipboardManager::class.java)
                clipboard.setPrimaryClip(ClipData.newPlainText("diagnostics", report))
                Toast.makeText(context, R.string.diag_copied, Toast.LENGTH_SHORT).show()
            },
            onShare = {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, report)
                context.startActivity(Intent.createChooser(send, null))
            },
            onRefresh = { refresh++ },
        )
        MoneySection(stringResource(R.string.diag_details)) {
            if (app != null) {
                val wakes = remember(refresh) { WakeSummaries.summarize(app.tasks.wakeLedger.data(), LocalDate.now()) }
                WakeCountersBlock(wakes)
                ScreenCountersSection(app, refresh)
                PerfBaselineSection(app, refresh)
            }
            LogFold(loaded?.logLines.orEmpty()) {
                DiagLog.clear()
                refresh++
            }
            if (report.isNotBlank()) ReportFold(report)
            NanoPanel()
        }
    }
}

/** The engine in one sentence with its repair and, when the guard has given up, one more try. */
@Composable
private fun EngineNow(
    app: ClaventApp,
    onChanged: () -> Unit,
) {
    val alive by app.dshEngine.alive.collectAsState()
    val guard = app.dshEngine.crashGuard
    EngineSaid(
        stand =
            when {
                guard.isTripped() -> EngineStand.GAVE_UP
                alive -> EngineStand.WORKING
                else -> EngineStand.RESTING
            },
        crashes = crashTimes(guard.recentCrashes()),
        giveUpAt = guard.maxCrashes,
        auditFailures = app.auditFailureCount,
    ) {
        engineCrashLoopPanel(app, told = true, repair = { RepairEngineButton(app) { onChanged() } }) { onChanged() }
    }
}

/** Each way to the phone with its live state. */
@Composable
private fun Layers(
    app: ClaventApp,
    resumed: Int,
) {
    val health = rememberHealthInputs(resumed)
    val shizuku by ShizukuShell.state.collectAsState()
    val selfAdb by SelfAdbLink.state.collectAsState()
    val backend by app.settings.privilegedBackend.collectAsState()
    val rows =
        listOf(
            R.string.settings_privileged_backend_shizuku to shizukuLayerStatus(shizuku),
            R.string.perm_a11y to if (health.a11ySuspended) R.string.a11y_suspended to DiagPillTone.WARN else onOffLayerStatus(health.accessibility),
            R.string.phone_self_title to selfAdbLayerStatus(selfAdb, backendIncludesSelfAdb(backend)),
            R.string.perm_listener to onOffLayerStatus(health.notificationListener),
            R.string.bg_health_battery to
                if (health.batteryUnrestricted) {
                    R.string.bg_health_battery_ok to DiagPillTone.SUCCESS
                } else {
                    R.string.bg_health_battery_action to DiagPillTone.WARN
                },
        )
    LayersSection(rows.map { (name, status) -> DiagLayer(stringResource(name), stringResource(status.first), status.second) })
}

/** What to send when asking for help, and what is not in it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun ReportSection(
    ready: Boolean,
    onCopy: () -> Unit,
    onShare: () -> Unit,
    onRefresh: () -> Unit,
) {
    MoneySection(stringResource(R.string.diag_report_header), stringResource(R.string.diag_report_text)) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
            if (ready) {
                MoneyGo(stringResource(R.string.diag_copy), Modifier, onClick = onCopy)
                MoneyGo(stringResource(R.string.diag_export), Modifier, onClick = onShare)
            }
            MoneyGo(stringResource(R.string.diag_refresh), Modifier, onClick = onRefresh)
        }
    }
}

/** The newest lines of the log and its clearing. */
@Composable
internal fun LogFold(
    lines: List<DiagLine>,
    onClear: () -> Unit,
) {
    val newest = lines.lastOrNull()?.let { stringResource(R.string.diag_log_newest, it.time) }
    DiagFold(stringResource(R.string.diag_log_title), newest ?: stringResource(R.string.diag_log_empty)) {
        if (lines.isEmpty()) {
            MoneyNote(stringResource(R.string.diag_log_empty))
        } else {
            SelectionContainer { Column { lines.forEach { DiagLogLineView(it) } } }
            MoneyGo(stringResource(R.string.diag_clear), Modifier, Cp.colors.error, onClear)
        }
    }
}

/** The whole report as it is copied, in chunks so a screen reader does not get one endless text. */
@Composable
private fun ReportFold(report: String) {
    DiagFold(stringResource(R.string.diag_whole_report), stringResource(R.string.diag_whole_report_text)) {
        val chunks = remember(report) { report.lines().chunked(REPORT_CHUNK_LINES).map { it.joinToString("\n") } }
        SelectionContainer {
            Column(Modifier.padding(top = Space.xs)) {
                chunks.forEach { chunk ->
                    Text(
                        chunk,
                        style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                        color = Cp.colors.labelSecondary,
                    )
                }
            }
        }
    }
}
