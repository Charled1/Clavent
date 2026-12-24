package dev.clavent.ui.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLine
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.policy.ScreenCounters
import dev.clavent.policy.ScreenDayCounters

/**
 * A9 measurement on Diagnostics: today's screen-assistant looks, actions, redactions and refusals
 * by reason, from the local counter store (`screen-counters.json`). Counts only — no screen content.
 */
@Composable
internal fun ScreenCountersBlock(summary: ScreenDayCounters) {
    DiagFold(stringResource(R.string.screen_counters_title), stringResource(R.string.diag_screen_text, summary.looks, summary.actions)) {
        val refused =
            listOf(
                R.string.screen_counters_refused_secure to summary.refusedSecure,
                R.string.screen_counters_refused_off to summary.refusedOff,
                R.string.screen_counters_refused_locked to summary.refusedLocked,
                R.string.screen_counters_refused_finance to summary.refusedFinance,
                R.string.screen_counters_refused_budget to summary.refusedBudget,
                R.string.screen_counters_refused_busy to summary.refusedBusy,
            ).filter { it.second > 0 }
        MoneyLine(stringResource(R.string.screen_counters_looks), amount = summary.looks.toString())
        MoneyLine(stringResource(R.string.screen_counters_actions), amount = summary.actions.toString())
        MoneyLine(stringResource(R.string.screen_counters_redactions), amount = summary.redactions.toString(), last = refused.isEmpty())
        refused.forEachIndexed { i, (why, count) -> MoneyLine(stringResource(why), amount = count.toString(), last = i == refused.lastIndex) }
        if (refused.isEmpty()) MoneyNote(stringResource(R.string.diag_screen_none_refused))
    }
}

/** A9: the screen-assistant counters, recomputed when the page refreshes. */
@Composable
internal fun ScreenCountersSection(
    app: ClaventApp,
    refresh: Int,
) {
    val counters =
        remember(refresh) {
            ScreenCounters.attach(app.filesDir)
            ScreenCounters.snapshot()
        }
    ScreenCountersBlock(counters)
}
