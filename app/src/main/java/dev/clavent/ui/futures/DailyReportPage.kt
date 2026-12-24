package dev.clavent.ui.futures

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.askAssistant
import dev.clavent.diag.DiagLog
import dev.clavent.futures.DailyReport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The finished days of the active account and the running one, as the page shows them. */
internal data class DailyReportPage(
    val today: DailyReport?,
    val finished: List<DailyReport>,
)

/** Loads the reports (ADR-0095). A day the heartbeat has not reached yet is written here first. */
@Composable
internal fun rememberDailyReports(app: ClaventApp): DailyReportPage? {
    val changes by app.futures.store.changes.collectAsState()
    val testnet by app.futuresSettings.useTestnet.collectAsState()
    var page by remember(testnet) { mutableStateOf<DailyReportPage?>(null) }
    WhileStartedEffect(changes, testnet) {
        if (page != null) delay(RELOAD_MS)
        val reports = app.futures.dailyReports
        val loaded =
            runCatching {
                withContext(Dispatchers.IO) {
                    if (reports.due()) reports.write()
                    DailyReportPage(reports.today(), reports.all())
                }
            }
        val failure = loaded.exceptionOrNull()
        if (failure is CancellationException) throw failure
        if (failure != null) DiagLog.error("futures-report", "daily report page failed", failure)
        loaded.getOrNull()?.let { page = it }
    }
    return page
}

@Composable
internal fun DailyReportPanel(app: ClaventApp) {
    val context = LocalContext.current
    rememberDailyReports(app)?.let { shown ->
        DailyReportTab(shown) { day -> askAssistant(context, context.getString(R.string.daily_ask_prompt, day)) }
    }
}

private const val RELOAD_MS = 1_000L
