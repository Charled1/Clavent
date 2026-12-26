package dev.clavent.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.ui.chat.ChatTasksSheet
import dev.clavent.ui.chat.TaskRunningStopPill
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons

/** The right end of the chat's bar: the stop (or how free the agent is), a new chat, and what is used less in one menu. */
@Composable
internal fun ChatBarActions(
    app: ClaventApp,
    stop: (() -> Unit)?,
    home: Boolean,
    /** Only a chat with a session can have handed anything off (E2). */
    session: String?,
    onChats: () -> Unit,
    onJobs: () -> Unit,
    onTrace: () -> Unit,
) {
    // The stop takes the pill's place while something runs: a narrow phone has no room for both.
    if (stop != null) TaskRunningStopPill(stop) else ChatModePill(app)
    if (!home) {
        CpIconButton(CpIcons.Plus, stringResource(R.string.chat_new), { app.chat.newChat() }, tint = Cp.colors.labelPrimary)
    }
    var menu by remember { mutableStateOf(false) }
    var tasks by remember { mutableStateOf(false) }
    Box {
        CpIconButton(
            CpIcons.MoreVertical,
            stringResource(R.string.chat_more),
            { menu = true },
            tint = Cp.colors.labelPrimary,
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            if (!home) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.history_title)) },
                    onClick = {
                        menu = false
                        onChats()
                    },
                )
            }
            DropdownMenuItem(
                text = { Text(stringResource(R.string.jobs_background)) },
                onClick = {
                    menu = false
                    onJobs()
                },
            )
            if (session != null) {
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.chat_tasks_open)) },
                    onClick = {
                        menu = false
                        tasks = true
                    },
                )
            }
            DropdownMenuItem(text = { Text(stringResource(R.string.nav_traces)) }, onClick = {
                menu = false
                onTrace()
            })
        }
    }
    if (session != null && tasks) {
        ChatTasksSheet(
            app,
            session,
            onOpenAutomation = onJobs,
            onDismiss = { tasks = false },
        )
    }
}
