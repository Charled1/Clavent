package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.TaskOrigin
import dev.clavent.automation.TaskRunner
import dev.clavent.ui.chat.displayResultText
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.hairline
import java.text.DateFormat
import java.util.Date

/**
 * One automation task as a Stitch 48 reminder card: trigger-kind icon and schedule line on top
 * (with the last result appended when the task has one), the task name, then the prompt ("what
 * Clavent should do"), its condition and its last-run state as footnotes. All text comes from the
 * stored [AgentTask]; the card itself only formats it. Tap opens the editor, ⋯ runs/edits/deletes,
 * the switch pauses or resumes the task.
 */
@Composable
internal fun ReminderCard(
    t: AgentTask,
    running: Boolean,
    canRun: Boolean,
    actions: ReminderCardActions,
) {
    val context = LocalContext.current
    val triggerText =
        t.trigger.describe { id, a ->
            when (a.size) {
                0 -> context.getString(id)
                1 -> context.getString(id, a[0])
                else -> context.getString(id, a[0], a[1])
            }
        }
    val lastText = reminderLastText(t)?.let { displayResultText(it) }
    val metaText =
        if (lastText == null) {
            triggerText
        } else {
            triggerText + " · " + stringResource(R.string.reminders_last, lastText)
        }
    val promptLine = reminderPromptLine(t)
    val conditionText = reminderConditionText(t)
    val skipReasonRes = reminderSkipReasonRes(t.lastSkipReason)
    val skipText = skipReasonRes?.let { stringResource(it) }
    val statusText = reminderStatusText(t, running)
    val statusColor = reminderStatusColor(t, running)
    Column(
        Modifier
            .fillMaxWidth()
            .clip(Radius.panel)
            .background(Cp.colors.bgLayer1)
            .hairline(Radius.panel, Cp.colors.border)
            .clickable(onClickLabel = stringResource(R.string.auto_edit), onClick = actions.onEdit)
            .padding(Space.lg),
        verticalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        ReminderCardHeader(t, metaText, canRun, actions)
        Text(
            t.name,
            style = MaterialTheme.typography.titleLarge,
            color = if (t.enabled) Cp.colors.labelPrimary else Cp.colors.labelTertiary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (TaskOrigin.isAgent(t)) {
            AgentBadge()
        }
        val footnoteTexts = listOfNotNull(promptLine, conditionText, skipText)
        if (footnoteTexts.isNotEmpty() || statusText != null) {
            ReminderCardFootnotes(promptLine, conditionText, skipText, statusText, statusColor)
        }
    }
}

/** The card's last-run line: running, finished, or the last run's date; null before the first run. */
@Composable
private fun reminderStatusText(
    t: AgentTask,
    running: Boolean,
): String? {
    return when {
        running -> stringResource(R.string.auto_running)
        TaskRunner.isFinished(t) -> stringResource(R.string.auto_finished)
        t.lastRunAt > 0 ->
            stringResource(
                R.string.auto_last,
                DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(t.lastRunAt)),
            )
        else -> null
    }
}

/** The status dot's tone: blue while running, red after a failed run, green otherwise. */
@Composable
private fun reminderStatusColor(
    t: AgentTask,
    running: Boolean,
): Color {
    return when {
        running -> Cp.colors.info
        t.lastOk == false -> Cp.colors.error
        else -> Cp.colors.success
    }
}

/** The card's first row: kind icon in a circle, the schedule line, the ⋯ menu and the on/off switch. */
@Composable
private fun ReminderCardHeader(
    t: AgentTask,
    metaText: String,
    canRun: Boolean,
    actions: ReminderCardActions,
) {
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Box(
            Modifier.size(40.dp).clip(CircleShape).background(Cp.colors.bgModule),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                triggerIcon(t.trigger),
                null,
                Modifier.size(20.dp),
                tint = if (t.enabled) Cp.colors.accentText else Cp.colors.labelCaption,
            )
        }
        Text(
            metaText,
            style = MaterialTheme.typography.bodyMedium,
            color = if (t.enabled) Cp.colors.accentText else Cp.colors.labelTertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        ReminderMenu(canRun, actions)
        val label = stringResource(R.string.auto_enabled_for, t.name)
        CpSwitch(
            checked = t.enabled,
            onCheckedChange = actions.onToggle,
            modifier = Modifier.semantics { contentDescription = label },
        )
    }
}

/** The ⋯ menu: edit, run now, delete (mockup 48's overflow menu, with this screen's existing labels). */
@Composable
internal fun ReminderMenu(
    canRun: Boolean,
    actions: ReminderCardActions,
) {
    var menu by remember { mutableStateOf(false) }
    Box {
        CpIconButton(
            CpIcons.MoreVertical,
            stringResource(R.string.history_actions),
            { menu = true },
            tint = Cp.colors.labelTertiary,
        )
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.auto_edit)) },
                leadingIcon = { Icon(CpIcons.Edit, null, Modifier.size(18.dp)) },
                onClick = {
                    menu = false
                    actions.onEdit()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.auto_run_now)) },
                leadingIcon = {
                    Icon(CpIcons.Refresh, null, Modifier.size(18.dp), tint = Cp.colors.accentText)
                },
                enabled = canRun,
                onClick = {
                    menu = false
                    actions.onRun()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(R.string.remove), color = Cp.colors.error) },
                leadingIcon = { Icon(CpIcons.Trash, null, Modifier.size(18.dp), tint = Cp.colors.error) },
                onClick = {
                    menu = false
                    actions.onDelete()
                },
            )
        }
    }
}

/** B2/B3: why the last scheduled wake did not run (the budget refusal stored on the task). */
@Composable
private fun SkipReasonLine(skipText: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Icon(CpIcons.Clock, null, Modifier.size(16.dp), tint = Cp.colors.accentText)
        Text(
            stringResource(R.string.reminders_last_skip, skipText),
            style = MaterialTheme.typography.bodyMedium,
            color = Cp.colors.labelSecondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

/** B3: the visible "Ajan kurdu" badge on a card for a task the agent created. */
@Composable
private fun AgentBadge() {
    Text(
        stringResource(R.string.auto_agent_badge),
        style = MaterialTheme.typography.labelSmall,
        color = Cp.colors.accentText,
        maxLines = 1,
        modifier =
            Modifier.clip(CircleShape).background(Cp.colors.bgModule)
                .padding(horizontal = Space.md, vertical = Space.xs),
    )
}

/** The lines under the card's divider: what Clavent should do, its condition, its skip reason and last-run state. */
@Composable
private fun ReminderCardFootnotes(
    promptLine: String?,
    conditionText: String?,
    skipText: String?,
    statusText: String?,
    statusColor: Color,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        HorizontalDivider(thickness = Hairline, color = Cp.colors.border)
        if (promptLine != null) {
            Text(
                promptLine,
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.labelSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (conditionText != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                Icon(CpIcons.Refresh, null, Modifier.size(16.dp), tint = Cp.colors.accentText)
                Text(
                    stringResource(R.string.reminders_condition, conditionText),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cp.colors.labelSecondary,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
            }
        }
        if (skipText != null) {
            SkipReasonLine(skipText)
        }
        if (statusText != null) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.sm),
            ) {
                StateDot(statusColor)
                Text(
                    statusText,
                    style = MaterialTheme.typography.labelSmall,
                    color = Cp.colors.labelTertiary,
                    maxLines = 1,
                )
            }
        }
    }
}

/** The list's footer pill (mockup 48): active count and today's checks, from the real stores. */
@Composable
internal fun ReminderSummaryPill(text: String) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(CircleShape)
            .background(Cp.colors.bgLayer1)
            .hairline(CircleShape, Cp.colors.border)
            .padding(horizontal = Space.xl, vertical = Space.md),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        StateDot(Cp.colors.accent, size = 8.dp)
        Text(
            text,
            style = MaterialTheme.typography.bodyMedium,
            color = Cp.colors.labelSecondary,
        )
    }
}
