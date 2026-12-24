package dev.clavent.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.ui.theme.Hairline
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

private const val PROMPT_MIN_LINES = 3
private const val STEP_NUMBER = "1"

/** Koşul: the free-text condition Clavent checks at run time, and the idle-only switch for timed tasks. */
@Composable
internal fun ConditionSection(
    state: TaskEditorState,
    last: Boolean,
) {
    TimelineSection(stringResource(R.string.task_section_condition), last) {
        EditorCard {
            OutlinedTextField(
                state.condition,
                { state.condition = it },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.task_condition)) },
                placeholder = { Text(stringResource(R.string.task_condition_hint)) },
                singleLine = true,
            )
            if (state.timed) {
                HorizontalDivider(thickness = Hairline, color = Cp.colors.border)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = Space.touch),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(stringResource(R.string.task_idle_only))
                        Text(
                            stringResource(R.string.task_idle_only_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = Cp.colors.labelTertiary,
                        )
                    }
                    CpSwitch(checked = state.idleOnly, onCheckedChange = { state.idleOnly = it })
                }
            }
        }
    }
}

/** Adımlar: what Clavent does (the prompt as step one), its name, run/remind mode and the advanced tool scope. */
@Composable
internal fun StepsSection(
    state: TaskEditorState,
    last: Boolean,
) {
    TimelineSection(stringResource(R.string.task_section_steps), last) {
        EditorCard {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(Space.md),
            ) {
                Text(STEP_NUMBER, style = MaterialTheme.typography.titleMedium, color = Cp.colors.accentText)
                OutlinedTextField(
                    state.prompt,
                    state::onPromptChange,
                    Modifier.weight(1f),
                    label = { Text(stringResource(R.string.auto_prompt)) },
                    minLines = PROMPT_MIN_LINES,
                )
            }
            val nameSupport: (@Composable () -> Unit)? =
                if (!state.nameTouched && state.name.isNotBlank()) {
                    { Text(stringResource(R.string.task_name_suggested)) }
                } else {
                    null
                }
            OutlinedTextField(
                state.name,
                state::onNameChange,
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.mcp_name)) },
                supportingText = nameSupport,
                singleLine = true,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                CpFilterChip(selected = !state.remindOnly, onClick = { state.remindOnly = false }, label = stringResource(R.string.task_mode_run))
                CpFilterChip(selected = state.remindOnly, onClick = {
                    state.remindOnly = true
                    state.type = "once"
                }, label = stringResource(R.string.task_mode_remind))
            }
            AdvancedTools(state)
            if (state.type == "notification") UntrustedNoteRow()
        }
    }
}

@Composable
private fun AdvancedTools(state: TaskEditorState) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md)
                .clickable(role = Role.Button) { state.advanced = !state.advanced }
                .padding(horizontal = Space.xs),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.task_advanced),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
            )
            Icon(
                if (state.advanced) CpIcons.ChevronDown else CpIcons.ChevronRight,
                null,
                Modifier.size(Space.lg + Space.xs),
                tint = Cp.colors.labelTertiary,
            )
        }
        AnimatedVisibility(state.advanced) {
            Column(verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                if (!state.remindOnly) {
                    Text(stringResource(R.string.task_allowed_tools), style = MaterialTheme.typography.labelLarge)
                    ToolChips(state.allowed) { state.allowed = it }
                }
            }
        }
    }
}

@Composable
private fun UntrustedNoteRow() {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Icon(CpIcons.Shield, null, Modifier.size(Space.lg), tint = c.accentText)
        Text(
            stringResource(R.string.task_untrusted_note),
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = c.labelSecondary,
        )
    }
}
