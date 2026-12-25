package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.budget.ui.MoneySection
import dev.clavent.ui.chat.displayResultText
import dev.clavent.ui.theme.ActionRow
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.RowDivider
import dev.clavent.ui.theme.RowText
import dev.clavent.ui.theme.Space
import java.text.DateFormat
import java.util.Date

@Composable
internal fun JobHistory(
    runs: List<QueuedTaskRun>,
    retry: (String) -> Unit,
) {
    val groups = remember(runs) { jobHistory(runs) }
    if (groups.isEmpty()) return
    var all by remember { mutableStateOf(false) }
    val shown = groups.values.flatMap { group -> if (all) group else group.take(RECENT_PER_JOB) }
    MoneySection(stringResource(R.string.jobs_recent)) {
        shown.forEach { run ->
            key(run.id) { JobRow(run, retry) }
            RowDivider()
        }
        val count = groups.values.sumOf { it.size }
        ActionRow(
            stringResource(if (all) R.string.jobs_less else R.string.jobs_all, count),
            icon = if (all) CpIcons.Collapse else CpIcons.ChevronDown,
        ) { all = !all }
    }
}

@Composable
private fun JobRow(
    run: QueuedTaskRun,
    retry: (String) -> Unit,
) {
    val status = jobStatus(run)
    val c = Cp.colors
    var open by remember(run.id) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().background(if (run.needsAttention) c.accentSoft else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.jobs_open)) { open = !open }
            .padding(horizontal = Space.lg, vertical = Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        val stamp = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(run.endedAt ?: run.createdAt))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            if (run.needsAttention) Icon(CpIcons.Bell, null, Modifier.size(18.dp), tint = c.accentText)
            RowText(run.request.name, stamp, Modifier.weight(1f))
            JobStatusText(status)
            Icon(if (open) CpIcons.ChevronDown else CpIcons.ChevronRight, null, Modifier.size(18.dp), tint = c.labelTertiary)
        }
        if (status != JobStatus.SKIPPED && !run.request.remindOnly) {
            Text(
                displayResultText(run.result.orEmpty()),
                maxLines = if (open) Int.MAX_VALUE else 2,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelSecondary,
            )
        }
        if (status == JobStatus.FAILED || status == JobStatus.CANCELLED) {
            CpButton(stringResource(R.string.queue_retry), { retry(run.id) }, primary = false, icon = CpIcons.Refresh)
        }
    }
}

@Composable
private fun JobStatusText(status: JobStatus) {
    val c = Cp.colors
    val (label, color) =
        when (status) {
            JobStatus.DONE -> R.string.jobs_done to c.success
            JobStatus.SKIPPED -> R.string.jobs_skipped to c.warn
            JobStatus.FAILED -> R.string.queue_failed to c.error
            JobStatus.CANCELLED -> R.string.queue_cancelled to c.labelSecondary
        }
    Text(
        stringResource(label),
        color = color,
        style = MaterialTheme.typography.labelSmall,
    )
}

private const val RECENT_PER_JOB = 2
