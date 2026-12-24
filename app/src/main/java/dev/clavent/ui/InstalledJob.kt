package dev.clavent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.Schedule
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.RowIcon
import dev.clavent.ui.theme.RowText
import dev.clavent.ui.theme.Space
import java.text.DateFormat
import java.time.LocalDateTime
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun BackgroundSheet(
    onBack: () -> Unit,
    onNew: () -> Unit,
    onBatch: () -> Unit,
    content: @Composable () -> Unit,
) {
    ModalBottomSheet(
        containerColor = Cp.colors.bgBase,
        onDismissRequest = onBack,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        CpTopBar(
            stringResource(R.string.jd_title),
            leading = {
                CpIconButton(CpIcons.Close, stringResource(R.string.back), onBack, tint = Cp.colors.labelPrimary)
            },
            actions = { NewJobMenu(onNew, onBatch) },
        )
        content()
    }
}

@Composable
private fun NewJobMenu(
    onNew: () -> Unit,
    onBatch: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Box {
        CpIconButton(CpIcons.Plus, stringResource(R.string.auto_new), { menu = true }, tint = Cp.colors.labelPrimary)
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            listOf(R.string.auto_new to onNew, R.string.batch_new to onBatch).forEach { (title, action) ->
                DropdownMenuItem(
                    text = { Text(stringResource(title)) },
                    onClick = {
                        menu = false
                        action()
                    },
                )
            }
        }
    }
}

@Composable
internal fun InstalledJob(
    task: AgentTask,
    running: Boolean,
    actions: ReminderCardActions,
) {
    val context = LocalContext.current
    val schedule =
        task.trigger.describe { id, args ->
            when (args.size) {
                0 -> context.getString(id)
                1 -> context.getString(id, args[0])
                else -> context.getString(id, args[0], args[1])
            }
        }
    // A one-time job's schedule already is its next run.
    val next = if (task.trigger.type == "once") null else Schedule.nextWake(listOf(task), LocalDateTime.now())
    val label = stringResource(R.string.auto_enabled_for, task.name)
    val nextLine =
        next?.let {
            val stamp = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it.atMillis))
            stringResource(R.string.jobs_next, stamp)
        }
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = stringResource(R.string.auto_edit), onClick = actions.onEdit)
            .padding(start = Space.lg, end = Space.lg, top = Space.md, bottom = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        RowIcon(
            if (task.enabled) triggerIcon(task.trigger) else CpIcons.Pause,
            tint = if (running) Cp.colors.success else Cp.colors.accentText,
        )
        Column(Modifier.weight(1f)) {
            RowText(task.name, listOfNotNull(schedule, nextLine).joinToString("\n"))
            reminderSkipReasonRes(task.lastSkipReason)?.let {
                Text(stringResource(it), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
            }
        }
        ReminderMenu(true, actions)
        CpSwitch(task.enabled, actions.onToggle, Modifier.semantics { contentDescription = label })
    }
}
