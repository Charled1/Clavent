package dev.clavent.ui.chat

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.JobInfo
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

private val SHELLS = setOf("bash", "shell", "pwsh", "terminal", "termux")

/** A command is told in words; any other job (a helper) carries a name of its own. */
internal fun JobInfo.isCommand(): Boolean = kind.lowercase() in SHELLS || label.isBlank()

/**
 * One background job as a line of the conversation, never a box: what it is in words and how long it took. The command
 * itself and what it printed open under it. [stop] and [output] are null where there is no engine to ask.
 */
@Composable
internal fun JobLine(
    info: JobInfo,
    now: Long,
    stop: (() -> Unit)? = null,
    output: (() -> Unit)? = null,
) {
    val c = Cp.colors
    var open by remember(info.id) { mutableStateOf(false) }
    val failed = info.status == "failed"
    Column(Modifier.fillMaxWidth().testTag("job-line")) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(role = Role.Button) { open = !open }.heightIn(min = Space.touch),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Text(
                    jobSaid(info, now),
                    Modifier.weight(1f, fill = false),
                    style = MaterialTheme.typography.bodyMedium,
                    color =
                        when {
                            failed -> c.warn
                            info.running -> c.labelPrimary
                            else -> c.labelTertiary
                        },
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(CpIcons.ChevronRight, null, Modifier.size(16.dp).rotate(if (open) 90f else 0f), tint = c.labelTertiary)
            }
            if (stop != null && info.status == JobInfo.RUNNING) WorkGo(stringResource(R.string.job_stop), "job-stop", stop)
        }
        AnimatedVisibility(open) { JobInside(info, failed, output) }
    }
}

/** "Bir komut çalıştırdım · 0:02" */
@Composable
private fun jobSaid(
    info: JobInfo,
    now: Long,
): String {
    val voice = StepVoice.of("bash", "")
    val what = if (info.isCommand()) stringResource(if (info.running) voice.now else voice.did) else info.label
    val told =
        when (info.status) {
            "failed" -> stringResource(R.string.say_line_failed, what)
            "completed", JobInfo.RUNNING -> what
            else -> stringResource(R.string.job_status_line, what, stringResource(jobStatusRes(info.status)))
        }
    val end = info.finishedAt ?: now
    // A job done at once has no time worth saying.
    return if (end - info.startedAt < SECOND) told else stringResource(R.string.job_status_line, told, jobDuration(info.startedAt, end))
}

@Composable
private fun JobInside(
    info: JobInfo,
    failed: Boolean,
    output: (() -> Unit)?,
) {
    val c = Cp.colors
    Column(Modifier.fillMaxWidth()) {
        if (info.isCommand() && info.label.isNotBlank()) {
            SelectionContainer {
                Text(
                    info.label,
                    Modifier.fillMaxWidth().clip(Radius.md).background(c.codeBlock).padding(Space.md),
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = c.labelSecondary,
                )
            }
        }
        // "exit code: 0" tells nobody anything; the reason of a failure does.
        info.detail?.takeIf { failed && it.isNotBlank() }?.let {
            Text(it, Modifier.padding(top = Space.sm), style = MaterialTheme.typography.bodySmall, color = c.labelSecondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (output != null) WorkGo(stringResource(R.string.job_output), "job-output", output)
    }
}

/** [JobLine] on the running engine: Stop while it runs, and what it printed. */
@Composable
internal fun LiveJobLine(info: JobInfo) {
    val chat = (LocalContext.current.applicationContext as? ClaventApp)?.chat
    var showOutput by remember(info.id) { mutableStateOf(false) }
    JobLine(info, jobClock(info.running), chat?.let { { it.killJob(info.id) } }, chat?.let { { showOutput = true } })
    if (showOutput && chat != null) JobOutputDialog(chat, info) { showOutput = false }
}

private const val SECOND = 1_000L
