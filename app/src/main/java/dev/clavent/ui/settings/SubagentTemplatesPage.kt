package dev.clavent.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.engine.BuiltinSubagentTemplates
import dev.clavent.engine.SubagentTemplateDef
import dev.clavent.engine.SubagentTemplateStore
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

private val BUILTIN_IDS = BuiltinSubagentTemplates.list.map { it.id }.toSet()

/**
 * Settings → helpers: the ready-made ones and the user's own. The ready-made ones are read-only; the user's own open
 * where they stand to be changed or deleted. Every change is stored at once but only reaches the engine at its next
 * start (the page says so).
 */
@Composable
fun SubagentTemplatesPage() {
    val context = LocalContext.current
    val store = remember { SubagentTemplateStore(context.filesDir) }
    var templates by remember { mutableStateOf(store.all()) }
    var editing by remember { mutableStateOf<SubagentTemplateDef?>(null) }
    var creating by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<SubagentTemplateDef?>(null) }

    fun closeEditor() {
        creating = false
        editing = null
    }
    if (creating || editing != null) {
        BackHandler { closeEditor() }
        SubagentTemplateEditor(
            existing = editing,
            takenIds = templates.filter { it.id !in BUILTIN_IDS && it.id != editing?.id }.map { it.id }.toSet(),
            onDismiss = { closeEditor() },
            onSave = { def ->
                val error = store.upsert(def)
                if (error == null) {
                    templates = store.all()
                    closeEditor()
                }
                error
            },
        )
        return
    }
    SubagentTemplatesContent(
        templates = templates,
        onNew = { creating = true },
        onEdit = { editing = it },
        onDelete = { deleting = it },
    )
    deleting?.let { def ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.subagent_template_delete_title, def.name)) },
            text = { Text(stringResource(R.string.subagent_template_delete_body)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        store.delete(def.id)
                        templates = store.all()
                        deleting = null
                    },
                ) { Text(stringResource(R.string.history_delete), color = Cp.colors.error) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.dialog_cancel)) }
            },
        )
    }
}

/** The page body, stateless: how many there are, the ready-made ones, the user's own, and what holds for all. */
@Composable
internal fun SubagentTemplatesContent(
    templates: List<SubagentTemplateDef>,
    onNew: () -> Unit = {},
    onEdit: (SubagentTemplateDef) -> Unit = {},
    onDelete: (SubagentTemplateDef) -> Unit = {},
) {
    val (ready, own) = templates.partition { it.id in BUILTIN_IDS }
    Column {
        MoneyHeadline(pluralStringResource(R.plurals.subagent_templates_count, templates.size, templates.size))
        MoneyNote(stringResource(R.string.subagent_templates_note))
        PlainSection(stringResource(R.string.helpers_ready)) {
            ready.forEach { def ->
                PlainLine(templateName(def), "${templateDescription(def)}\n${helperToolLine(def.allowedTools)}", last = def == ready.last())
            }
        }
        PlainSection(stringResource(R.string.helpers_own), stringResource(R.string.helpers_own_none).takeIf { own.isEmpty() }) {
            own.forEach { def ->
                DiagFold(def.name, "${templateDescription(def)}\n${helperToolLine(def.allowedTools)}", last = def == own.last()) {
                    PlainActs {
                        DiagGo(stringResource(R.string.subagent_template_edit), onClick = { onEdit(def) })
                        MoneyGo(stringResource(R.string.history_delete), Modifier, Cp.colors.error) { onDelete(def) }
                    }
                }
            }
            MoneyGo(stringResource(R.string.subagent_templates_new), Modifier, onClick = onNew)
        }
        MoneyNote(stringResource(R.string.subagent_templates_next_launch), Modifier.padding(vertical = Space.md))
    }
}

/** What a helper may use, in words: the kinds of tools, not every tool's name. */
@Composable
private fun helperToolLine(tools: List<String>): String {
    if (tools.isEmpty()) return stringResource(R.string.subagent_templates_unrestricted)
    val groups = helperToolGroups(tools).map { stringResource(it) }
    val others = if (hasOtherTools(tools)) listOf(stringResource(R.string.helpers_tools_other)) else emptyList()
    return stringResource(R.string.helpers_uses, (groups + others).joinToString(", ") { it.lowercase() })
}

/** Localized name for a built-in (by id); a user template's own name otherwise. */
@Composable
private fun templateName(def: SubagentTemplateDef): String =
    when (def.id) {
        "researcher" -> stringResource(R.string.subagent_preset_researcher)
        "budget-analyst" -> stringResource(R.string.subagent_preset_budget)
        "calendar-organizer" -> stringResource(R.string.subagent_preset_calendar)
        "document-maker" -> stringResource(R.string.subagent_preset_document)
        "screen-operator" -> stringResource(R.string.subagent_preset_screen)
        else -> def.name
    }

/** Localized description for a built-in; a user template's own, falling back to its instructions. */
@Composable
private fun templateDescription(def: SubagentTemplateDef): String =
    when (def.id) {
        "researcher" -> stringResource(R.string.subagent_preset_researcher_desc)
        "budget-analyst" -> stringResource(R.string.subagent_preset_budget_desc)
        "calendar-organizer" -> stringResource(R.string.subagent_preset_calendar_desc)
        "document-maker" -> stringResource(R.string.subagent_preset_document_desc)
        "screen-operator" -> stringResource(R.string.subagent_preset_screen_desc)
        else -> def.description.ifBlank { def.instructions.lineSequence().first() }
    }
