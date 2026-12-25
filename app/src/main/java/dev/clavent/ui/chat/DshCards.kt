package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.ChatSession
import dev.clavent.chat.JobInfo
import dev.clavent.chat.JobRpc
import dev.clavent.chat.runningJobs
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.hairline
import dev.clavent.ui.theme.panelFill
import kotlinx.coroutines.delay

/** E13: the model's reasoning for a step, folded to one line until tapped. */
@Composable
fun ReasoningRow(
    key: String,
    text: String,
) {
    var open by rememberSaveable(key) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.xs).clip(Radius.md).clickable { open = !open }.padding(vertical = Space.xs),
    ) {
        Text(
            stringResource(if (open) R.string.chat_reasoning_hide else R.string.chat_reasoning),
            style = MaterialTheme.typography.labelMedium,
            color = Cp.colors.labelSecondary,
        )
        if (open) {
            Text(
                stripReasoningMarkdown(text),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelSecondary,
            )
        }
    }
}

/**
 * Item 1 (2026-12-10) + Stitch 22: a mid-turn status text the model sent while working — a muted
 * interim card under a "While working" label (tap expands), never styled like the final reply.
 */
@Composable
fun InterimRow(
    key: String,
    text: String,
) {
    val c = Cp.colors
    var open by rememberSaveable(key) { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.xs).clip(Radius.lg).panelFill()
            .hairline(Radius.lg, c.border).clickable { open = !open }.padding(Space.md),
        verticalArrangement = Arrangement.spacedBy(Space.xxs),
    ) {
        Text(
            stringResource(R.string.chat_interim),
            style = MaterialTheme.typography.labelSmall,
            color = c.labelTertiary,
        )
        if (open) {
            SelectionContainer {
                Text(text, style = MaterialTheme.typography.bodyMedium, color = c.labelSecondary)
            }
        } else {
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = c.labelSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** E13: string for a job status. */
fun jobStatusRes(status: String): Int =
    when (status) {
        JobInfo.RUNNING -> R.string.job_running
        JobInfo.STOPPING -> R.string.job_stopping
        "completed" -> R.string.job_completed
        "failed" -> R.string.job_failed
        "killed" -> R.string.job_killed
        else -> R.string.job_unknown
    }

/** m:ss (or h:mm:ss) between two times; no words, so it reads the same in both languages. */
fun jobDuration(
    from: Long,
    to: Long,
): String {
    val s = ((to - from).coerceAtLeast(0) / 1000)
    return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
}

/** E13: one background job: what runs, its state and how long; [actions] adds the job's buttons (Task 3). */
@Composable
fun JobCard(
    info: JobInfo,
    now: Long = System.currentTimeMillis(),
    actions: @Composable () -> Unit = {},
) {
    val failed = info.status == "failed"
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.xs).clip(Radius.md).background(Cp.colors.codeBlock).padding(Space.md),
    ) {
        Text(
            info.label.ifBlank { info.kind },
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            val elapsed = remember(info, now) { jobDuration(info.startedAt, info.finishedAt ?: now) }
            Text(
                stringResource(R.string.job_status_line, stringResource(jobStatusRes(info.status)), elapsed),
                style = MaterialTheme.typography.labelSmall,
                color = if (failed) Cp.colors.error else Cp.colors.labelSecondary,
                modifier = Modifier.weight(1f),
            )
            actions()
        }
        info.detail?.takeIf { it.isNotBlank() }?.let {
            Text(
                it,
                style = MaterialTheme.typography.labelSmall,
                color = Cp.colors.labelTertiary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** E13: a second-by-second clock for running jobs' elapsed time; a still value otherwise. */
@Composable
fun jobClock(running: Boolean): Long {
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    if (running) {
        LaunchedEffect(Unit) {
            while (true) {
                delay(1000)
                now = System.currentTimeMillis()
            }
        }
    }
    return now
}

/** E13: a job card with its buttons: Stop while it runs, and its output. */
@Composable
fun LiveJobCard(
    chat: ChatSession,
    info: JobInfo,
) {
    var showOutput by remember(info.id) { mutableStateOf(false) }
    JobCard(info, now = jobClock(info.running)) {
        if (info.status == JobInfo.RUNNING) {
            TextButton(onClick = { chat.killJob(info.id) }) { Text(stringResource(R.string.job_stop)) }
        }
        TextButton(onClick = { showOutput = true }) { Text(stringResource(R.string.job_output)) }
    }
    if (showOutput) JobOutputDialog(chat, info) { showOutput = false }
}

/** E13: the last part of what the job printed (read from the engine when opened). */
@Composable
internal fun JobOutputDialog(
    chat: ChatSession,
    info: JobInfo,
    onClose: () -> Unit,
) {
    val output by androidx.compose.runtime.produceState<JobRpc.Output?>(null, info.id) {
        value = chat.jobOutput(info.id)
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(info.label.ifBlank { info.kind }, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                val o = output
                if (o?.truncated == true) {
                    Text(
                        stringResource(R.string.job_output_truncated),
                        style = MaterialTheme.typography.labelSmall,
                        color = Cp.colors.labelTertiary,
                    )
                }
                Text(
                    if (o == null || o.text.isBlank()) stringResource(R.string.job_output_empty) else o.text,
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                )
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.dialog_close)) } },
    )
}

/** E13: how many of the open chat's jobs run; tap for the agent tree (Stitch 33). */
@Composable
fun JobsStrip(app: ClaventApp) {
    val items by app.chat.items.collectAsState()
    val running = remember(items) { runningJobs(items) }
    var open by remember { mutableStateOf(false) }
    if (running.isEmpty()) return
    Text(
        stringResource(R.string.job_badge, running.size),
        Modifier.fillMaxWidth().clickable { open = true }.padding(horizontal = Space.md, vertical = Space.xs),
        style = MaterialTheme.typography.labelMedium,
        color = Cp.colors.accentText,
    )
    // Stitch 33: the strip opens the background-agent tree (jobs + subagents), not a plain list dialog.
    if (open) AgentTreeDialog(app.chat, onClose = { open = false }, limits = app.settings.agentLimits.value)
}
