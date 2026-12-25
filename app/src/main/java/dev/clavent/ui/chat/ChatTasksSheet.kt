package dev.clavent.ui.chat

import android.content.ClipData
import android.content.ClipboardManager
import android.text.format.DateFormat
import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.ChatTasks
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunState
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import java.util.Date

/**
 * E2: "Tasks in this chat" (spec 2026-11-28-chat-tasks-design). Tasks created here and runs started from here; the
 * runs list follows the live run ledger, so a running template step moves to done while the sheet is open.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatTasksSheet(
    app: ClaventApp,
    session: String,
    onOpenAutomation: () -> Unit,
    onDismiss: () -> Unit,
) {
    val ctx = LocalContext.current
    val tasks by app.tasks.tasks.collectAsState()
    val runs by app.tasks.runHistory.collectAsState()
    val view = remember(session, tasks, runs) { ChatTasks.of(session, tasks, runs) }
    var result by remember { mutableStateOf<QueuedTaskRun?>(null) }
    val time = remember(ctx) { DateFormat.getTimeFormat(ctx) }

    fun at(ms: Long?) = ms?.takeIf { it > 0 }?.let { time.format(Date(it)) }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = Space.lg).padding(bottom = Space.lg).navigationBarsPadding()
                .heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            Text(stringResource(R.string.chat_tasks_title), style = MaterialTheme.typography.titleMedium)
            if (view.tasks.isEmpty() && view.runs.isEmpty()) {
                Text(stringResource(R.string.chat_tasks_empty), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
            }
            if (view.tasks.isNotEmpty()) {
                Section(stringResource(R.string.chat_tasks_created))
                view.tasks.forEach { t ->
                    TaskRow(app, t, at(t.lastRunAt), onRun = {
                        app.tasks.run(t.id, origin = session)
                        Toast.makeText(ctx, ctx.getString(R.string.chat_tasks_started_toast), Toast.LENGTH_SHORT).show()
                    }, onOpen = {
                        onDismiss()
                        onOpenAutomation()
                    })
                }
            }
            if (view.runs.isNotEmpty()) {
                Section(stringResource(R.string.chat_tasks_started))
                view.runs.forEach { r ->
                    Row2(
                        r.request.name,
                        listOfNotNull(stringResource(stateText(r.state)), at(r.endedAt ?: r.startedAt ?: r.createdAt)).joinToString(" · "),
                        onClick = if (r.result.isNullOrBlank()) null else ({ result = r }),
                    )
                }
            }
        }
    }

    result?.let { r ->
        val shown = displayResultText(r.result.orEmpty())
        AlertDialog(
            onDismissRequest = { result = null },
            title = { Text(r.request.name) },
            text = {
                SelectionContainer(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    Text(shown, style = MaterialTheme.typography.bodyMedium)
                }
            },
            confirmButton = { TextButton(onClick = { result = null }) { Text(stringResource(R.string.dialog_close)) } },
            dismissButton = {
                TextButton(onClick = {
                    ctx.getSystemService(ClipboardManager::class.java)
                        ?.setPrimaryClip(ClipData.newPlainText(ctx.getString(R.string.chat_tasks_result), shown))
                    result = null
                }) { Text(stringResource(R.string.chat_tasks_copy)) }
            },
        )
    }
}

private fun stateText(s: TaskRunState) =
    when (s) {
        TaskRunState.QUEUED -> R.string.run_state_queued
        TaskRunState.RUNNING -> R.string.run_state_running
        TaskRunState.SUCCEEDED -> R.string.run_state_succeeded
        TaskRunState.FAILED -> R.string.run_state_failed
        TaskRunState.CANCELLED -> R.string.run_state_cancelled
    }

@Composable
private fun Section(text: String) {
    Text(text, style = MaterialTheme.typography.labelLarge, color = Cp.colors.accentText, modifier = Modifier.padding(top = Space.sm))
}

@Composable
private fun TaskRow(
    app: ClaventApp,
    t: AgentTask,
    lastAt: String?,
    onRun: () -> Unit,
    onOpen: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    val last =
        when {
            lastAt == null -> stringResource(R.string.chat_tasks_never)
            t.lastOk == false -> "✗ $lastAt"
            else -> "✓ $lastAt"
        }
    val onOff = stringResource(if (t.enabled) R.string.chat_tasks_on else R.string.chat_tasks_off)
    Box {
        Row2(t.name, listOf(app.tasks.describe(t.trigger), onOff, last).joinToString(" · "), onClick = { menu = true })
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(text = { Text(stringResource(R.string.chat_tasks_run_now)) }, onClick = {
                menu = false
                onRun()
            })
            DropdownMenuItem(text = { Text(stringResource(R.string.chat_tasks_open_automation)) }, onClick = {
                menu = false
                onOpen()
            })
        }
    }
}

@Composable
private fun Row2(
    title: String,
    detail: String,
    onClick: (() -> Unit)?,
) {
    Column(
        Modifier.fillMaxWidth().heightIn(min = Space.touch).let { m ->
            if (onClick == null) m else m.clickable(role = Role.Button, onClick = onClick)
        }.padding(horizontal = Space.xs, vertical = Space.xs),
    ) {
        Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            detail,
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
