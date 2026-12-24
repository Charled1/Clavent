package dev.clavent.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.chat.Step
import dev.clavent.chat.StepState
import dev.clavent.chat.TrayKind
import dev.clavent.chat.foldSteps
import dev.clavent.chat.trayEntries
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

/** I/8: one step with its mark: ✓ done, ● running, ○ waiting. */
@Composable
private fun StepRow(step: Step) {
    val (mark, color) =
        when (step.state) {
            StepState.DONE -> "✓" to Cp.colors.labelTertiary
            StepState.ACTIVE -> "●" to Cp.colors.accentText
            StepState.PENDING -> "○" to Cp.colors.labelSecondary
        }
    Row(horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(mark, style = MaterialTheme.typography.bodySmall, color = color)
        Text(
            step.text,
            style = MaterialTheme.typography.bodySmall,
            color = if (step.state == StepState.DONE) Cp.colors.labelTertiary else Cp.colors.labelPrimary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** I/8: the steps of a list, long lists folding their finished steps into one count. */
@Composable
internal fun StepList(items: List<Step>) {
    val folded = remember(items) { foldSteps(items) }
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        if (folded.doneHidden > 0) {
            Text(
                stringResource(R.string.task_steps_hidden, pluralStringResource(R.plurals.steps, folded.doneHidden, folded.doneHidden)),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
        folded.shown.forEach { StepRow(it) }
    }
}

/** I/8: the one line a finished task leaves in the chat; tap shows its steps. */
@Composable
fun TaskSummaryRow(item: ChatItem.TaskSummary) {
    var open by rememberSaveable(item.key) { mutableStateOf(false) }
    val elapsed = jobDuration(0, item.elapsedMs)
    Column(
        Modifier.fillMaxWidth().padding(vertical = Space.xs).clip(Radius.md).clickable { open = !open }.padding(vertical = Space.xs),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Text(
            stringResource(
                when (item.kind) {
                    dev.clavent.chat.SummaryKind.CHECK -> R.string.task_summary_check
                    dev.clavent.chat.SummaryKind.DONE ->
                        if (item.checked) R.string.task_summary_checked else R.string.task_summary_done
                    dev.clavent.chat.SummaryKind.PARTIAL -> R.string.task_summary_partial
                    dev.clavent.chat.SummaryKind.STOPPED -> R.string.task_summary_stopped
                },
                item.done,
                item.total,
                elapsed,
            ),
            style = MaterialTheme.typography.labelMedium,
            color = if (item.kind == dev.clavent.chat.SummaryKind.DONE) Cp.colors.success else Cp.colors.labelSecondary,
        )
        item.unconfirmed?.let {
            Text(
                it,
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelPrimary,
            )
        }
        if (open && item.items.isNotEmpty()) StepList(item.items)
    }
}

/** I/8: works running outside the open chat — other chats and scheduled tasks — one line each, above the composer. */
@Composable
fun WorkTray(
    app: dev.clavent.ClaventApp,
    onOpenAutomation: () -> Unit,
) {
    val chats by app.chat.trayChats.collectAsState()
    val runs by app.tasks.runHistory.collectAsState()
    val tray = remember(chats, runs) { trayEntries(chats, runs) }
    if (tray.entries.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.md)) {
        tray.entries.forEach { e ->
            val text =
                when (e.kind) {
                    TrayKind.CHAT ->
                        listOfNotNull(
                            if (e.total > 0) stringResource(R.string.tray_chat_steps, e.title, e.done, e.total) else e.title,
                            e.active,
                        ).joinToString(" · ")
                    TrayKind.TASK -> stringResource(R.string.tray_task_running, e.title)
                }
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(Radius.md)
                    .clickable { if (e.kind == TrayKind.CHAT) app.chat.openTray(e.key) else onOpenAutomation() }
                    .padding(vertical = Space.xs),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                Text("●", style = MaterialTheme.typography.labelMedium, color = Cp.colors.accentText)
                Text(text, style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelSecondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (tray.more > 0) {
            Text(
                stringResource(R.string.tray_more, tray.more),
                Modifier.padding(vertical = Space.xs),
                style = MaterialTheme.typography.labelSmall,
                color = Cp.colors.labelTertiary,
            )
        }
    }
}
