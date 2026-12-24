package dev.clavent.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.automation.WakeSummary
import dev.clavent.budget.ui.MoneyLine

/**
 * B1 measurement on Diagnostics: today's wakes, alarm deliveries, runs and skips plus the 7-day failure rate and
 * battery range, all from the local wake ledger (`automation/wake-ledger.json`). Counters only — no task content.
 */
@Composable
internal fun WakeCountersBlock(summary: WakeSummary) {
    DiagFold(stringResource(R.string.wake_counters_title), stringResource(R.string.diag_wake_text, summary.todayWakes, summary.todayRuns)) {
        MoneyLine(stringResource(R.string.wake_wakes_today), amount = summary.todayWakes.toString())
        MoneyLine(stringResource(R.string.wake_alarms_today), amount = summary.todayAlarms.toString())
        MoneyLine(stringResource(R.string.wake_runs_today), amount = stringResource(R.string.wake_runs_value, summary.todayRuns, summary.windowRuns))
        MoneyLine(
            stringResource(R.string.wake_failures_7d),
            amount = stringResource(R.string.wake_failures_value, summary.windowFailures, summary.failurePercent),
        )
        MoneyLine(stringResource(R.string.wake_skips_today), amount = summary.todaySkips.toString())
        val batteryMin = summary.batteryMin
        val batteryMax = summary.batteryMax
        val battery =
            if (batteryMin == null || batteryMax == null) {
                stringResource(R.string.wake_battery_none)
            } else {
                stringResource(R.string.wake_battery_value, batteryMin, batteryMax)
            }
        MoneyLine(stringResource(R.string.wake_battery_7d), amount = battery)
        MoneyLine(stringResource(R.string.wake_queue_full), amount = summary.queueFullTotal.toString(), last = true)
    }
}
