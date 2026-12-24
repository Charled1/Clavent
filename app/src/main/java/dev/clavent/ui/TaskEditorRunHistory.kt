package dev.clavent.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunState
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot

/** How a recent run reads at a glance; colour is never the only signal (the state word is always shown). */
internal enum class RunTone { OK, FAILED, WAITING, NEUTRAL }

internal fun runToneOf(state: TaskRunState): RunTone =
    when (state) {
        TaskRunState.SUCCEEDED -> RunTone.OK
        TaskRunState.FAILED -> RunTone.FAILED
        TaskRunState.QUEUED, TaskRunState.RUNNING -> RunTone.WAITING
        TaskRunState.CANCELLED -> RunTone.NEUTRAL
    }

internal fun fallbackRunTone(ok: Boolean?): RunTone =
    when (ok) {
        true -> RunTone.OK
        false -> RunTone.FAILED
        null -> RunTone.NEUTRAL
    }

internal fun runStateLabelRes(state: TaskRunState): Int =
    when (state) {
        TaskRunState.QUEUED -> R.string.queue_queued
        TaskRunState.RUNNING -> R.string.queue_running
        TaskRunState.SUCCEEDED -> R.string.queue_succeeded
        TaskRunState.FAILED -> R.string.queue_failed
        TaskRunState.CANCELLED -> R.string.queue_cancelled
    }

internal data class RecentLine(
    val at: Long,
    val tone: RunTone,
    /** Queue-state wording; null when only the task's last-run time is known (no recorded outcome). */
    val labelRes: Int?,
)

private fun recentLines(
    runs: List<QueuedTaskRun>,
    initial: AgentTask,
): List<RecentLine> =
    when {
        runs.isNotEmpty() ->
            runs.take(EDITOR_RECENT_RUNS).map {
                RecentLine(it.createdAt, runToneOf(it.state), runStateLabelRes(it.state))
            }
        initial.lastRunAt <= 0 -> emptyList()
        else -> listOf(RecentLine(initial.lastRunAt, fallbackRunTone(initial.lastOk), fallbackLabelRes(initial.lastOk)))
    }

private fun fallbackLabelRes(ok: Boolean?): Int? =
    when (ok) {
        true -> R.string.queue_succeeded
        false -> R.string.queue_failed
        null -> null
    }

/** Son çalışmalar: this task's latest runs, newest first; hidden by the caller when there are none. */
@Composable
internal fun RecentRunsSection(
    runs: List<QueuedTaskRun>,
    initial: AgentTask,
    last: Boolean,
) {
    val lines = recentLines(runs, initial)
    if (lines.isEmpty()) return
    TimelineSection(stringResource(R.string.task_section_recent), last) {
        EditorCard {
            Column(Modifier.fillMaxWidth()) {
                lines.forEachIndexed { i, line ->
                    RecentRunRow(line, divider = i < lines.lastIndex)
                }
            }
        }
    }
}

@Composable
private fun RecentRunRow(
    line: RecentLine,
    divider: Boolean,
) {
    val c = Cp.colors
    val dot =
        when (line.tone) {
            RunTone.OK -> c.success
            RunTone.FAILED -> c.error
            RunTone.WAITING -> c.warn
            RunTone.NEUTRAL -> c.labelCaption
        }
    val labelColor =
        when (line.tone) {
            RunTone.OK -> c.success
            RunTone.FAILED -> c.error
            RunTone.WAITING -> c.warn
            RunTone.NEUTRAL -> c.labelTertiary
        }
    Row(
        Modifier.fillMaxWidth().heightIn(min = Space.touch),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        StateDot(dot)
        Text(runWhenText(line.at), style = MaterialTheme.typography.bodyMedium, color = c.labelPrimary)
        line.labelRes?.let { Text(stringResource(it), style = MaterialTheme.typography.bodyMedium, color = labelColor) }
    }
    if (divider) HorizontalDivider(thickness = Hairline, color = c.border)
}

@Composable
private fun runWhenText(atMs: Long): String {
    val zone = java.time.ZoneId.systemDefault()
    val whenTime = java.time.Instant.ofEpochMilli(atMs).atZone(zone)
    val time = java.time.format.DateTimeFormatter.ofLocalizedTime(java.time.format.FormatStyle.SHORT).format(whenTime)
    val today = java.time.LocalDate.now(zone)
    return when (whenTime.toLocalDate()) {
        today -> stringResource(R.string.task_run_today, time)
        today.minusDays(1) -> stringResource(R.string.task_run_yesterday, time)
        else ->
            java.time.format.DateTimeFormatter.ofLocalizedDateTime(
                java.time.format.FormatStyle.SHORT,
                java.time.format.FormatStyle.SHORT,
            ).format(whenTime)
    }
}
