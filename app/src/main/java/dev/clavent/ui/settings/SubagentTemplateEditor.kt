package dev.clavent.ui.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.engine.SubagentTemplateDef
import dev.clavent.engine.SubagentTemplateError
import dev.clavent.engine.SubagentTemplateStore
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.Space
import dev.clavent.ui.toolName

/** One group of the editor's tool checklist: a localized label over real engine/phone tool names. */
internal data class SubagentToolGroup(
    @StringRes val label: Int,
    val tools: List<String>,
)

/** The tools a template may allow, grouped as the editor shows them (bare phone ids, engine names). */
internal val SUBAGENT_TOOL_GROUPS: List<SubagentToolGroup> =
    listOf(
        SubagentToolGroup(R.string.subagent_tools_web, listOf("web_search", "web_fetch")),
        SubagentToolGroup(R.string.subagent_tools_files_read, listOf("read", "read_image", "glob", "grep")),
        SubagentToolGroup(R.string.subagent_tools_files_write, listOf("write", "edit")),
        SubagentToolGroup(R.string.subagent_tools_shell, listOf("bash")),
        SubagentToolGroup(R.string.subagent_tools_skill, listOf("skill")),
        SubagentToolGroup(
            R.string.subagent_tools_budget,
            listOf(
                "budget_status", "budget_outlook", "budget_plan", "budget_fund", "budget_inbox", "budget_balance", "budget_goals", "budget_limit", "budget_recurring",
                "budget_export", "budget_draft", "budget_add", "budget_edit", "budget_remove", "budget_saving",
                "budget_saving_move", "budget_goal_create", "budget_goal_set", "budget_goal_delete",
            ),
        ),
        SubagentToolGroup(
            R.string.subagent_tools_calendar,
            listOf("calendar_events", "calendar_free", "calendar_add", "calendar_update", "calendar_delete"),
        ),
        SubagentToolGroup(
            R.string.subagent_tools_screen,
            listOf(
                "screen_read", "screen_do", "screen_tap", "screen_type", "screen_scroll", "screen_swipe", "screen_drag",
                "screen_pinch", "screen_find_text", "screen_key", "screen_wait", "screen_capture",
                "screen_ocr", "screen_handoff",
            ),
        ),
        SubagentToolGroup(R.string.subagent_tools_docs, listOf("doc_create", "image_chart")),
    )

private fun uniqueSlug(
    name: String,
    takenIds: Set<String>,
): String {
    var slug = SubagentTemplateStore.slugify(name)
    var n = 2
    while (slug in takenIds) {
        val suffix = "-$n"
        val room = SubagentTemplateStore.MAX_ID_LENGTH - suffix.length
        slug = SubagentTemplateStore.slugify(name).take(room).trimEnd('-', '_') + suffix
        n++
    }
    return slug
}

/** The editor's working copy: field states seeded from the template being edited (or blank). */
private class EditorDraft(existing: SubagentTemplateDef?) {
    var name by mutableStateOf(existing?.name.orEmpty())
    var description by mutableStateOf(existing?.description.orEmpty())
    var instructions by mutableStateOf(existing?.instructions.orEmpty())
    var selected by mutableStateOf(existing?.allowedTools?.toSet().orEmpty())
}

/** The kinds of tools among [tools], in the editor's order. */
internal fun helperToolGroups(tools: List<String>): List<Int> = SUBAGENT_TOOL_GROUPS.filter { group -> group.tools.any { it in tools } }.map { it.label }

/** Whether [tools] holds a tool the editor has no group for. */
internal fun hasOtherTools(tools: List<String>): Boolean = tools.any { tool -> SUBAGENT_TOOL_GROUPS.none { tool in it.tools } }

/** Making or changing a helper, in the list's place: its name, what it is for, how it works and which tools it may use. */
@Composable
internal fun SubagentTemplateEditor(
    existing: SubagentTemplateDef?,
    takenIds: Set<String>,
    onDismiss: () -> Unit,
    onSave: (SubagentTemplateDef) -> SubagentTemplateError?,
) {
    val draft = remember(existing) { EditorDraft(existing) }
    var error by remember { mutableStateOf<SubagentTemplateError?>(null) }
    Column {
        MoneyHeadline(stringResource(if (existing == null) R.string.subagent_template_new_title else R.string.subagent_template_edit_title))
        Column(Modifier.padding(top = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.md)) {
            HelperField(R.string.subagent_template_name, R.string.subagent_template_name_hint, draft.name) { draft.name = it }
            HelperField(R.string.subagent_template_description, R.string.subagent_template_description_hint, draft.description, lines = 2) {
                draft.description = it
            }
            HelperField(R.string.subagent_template_instructions, R.string.subagent_template_instructions_hint, draft.instructions, lines = 4) {
                draft.instructions = it
            }
        }
        PlainSection(stringResource(R.string.subagent_template_tools), stringResource(R.string.subagent_template_tools_hint)) {
            SUBAGENT_TOOL_GROUPS.forEach { group ->
                val on = group.tools.count { it in draft.selected }
                DiagFold(
                    stringResource(group.label),
                    if (on == 0) null else stringResource(R.string.helpers_tools_on, on, group.tools.size),
                    last = group == SUBAGENT_TOOL_GROUPS.last(),
                ) {
                    group.tools.forEach { tool ->
                        val last = tool == group.tools.last()
                        PlainSwitch(toolName(tool), null, tool in draft.selected, last = last) { allow ->
                            draft.selected = if (allow) draft.selected + tool else draft.selected - tool
                        }
                    }
                }
            }
        }
        error?.let { e ->
            Text(
                stringResource(templateErrorText(e)),
                Modifier.padding(top = Space.md),
                style = MaterialTheme.typography.bodyMedium,
                color = Cp.colors.warn,
            )
        }
        CpButton(
            stringResource(R.string.dialog_save),
            onClick = {
                val def =
                    SubagentTemplateDef(
                        id = existing?.id ?: uniqueSlug(draft.name, takenIds),
                        name = draft.name,
                        description = draft.description,
                        instructions = draft.instructions,
                        allowedTools = SUBAGENT_TOOL_GROUPS.flatMap { it.tools }.filter { it in draft.selected },
                    )
                error = onSave(def)
            },
            modifier = Modifier.fillMaxWidth().padding(top = Space.lg),
            primary = true,
        )
        MoneyGo(stringResource(R.string.dialog_cancel), Modifier, Cp.colors.labelSecondary, onDismiss)
    }
}

@Composable
private fun HelperField(
    @StringRes label: Int,
    @StringRes hint: Int,
    value: String,
    lines: Int = 1,
    onValue: (String) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        Text(stringResource(label), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        OutlinedTextField(
            value = value,
            onValueChange = onValue,
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text(stringResource(hint)) },
            singleLine = lines == 1,
            minLines = lines,
        )
    }
}

private fun templateErrorText(error: SubagentTemplateError): Int =
    when (error) {
        SubagentTemplateError.BAD_NAME -> R.string.subagent_template_error_name
        SubagentTemplateError.BAD_DESCRIPTION -> R.string.subagent_template_error_description
        SubagentTemplateError.BAD_INSTRUCTIONS -> R.string.subagent_template_error_instructions
        SubagentTemplateError.BAD_TOOL -> R.string.subagent_template_error_tool
        SubagentTemplateError.BAD_ID -> R.string.subagent_template_error_id
        SubagentTemplateError.NOT_FOUND, SubagentTemplateError.IO -> R.string.subagent_template_error_generic
    }
