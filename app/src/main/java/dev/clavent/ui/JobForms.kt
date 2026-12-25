package dev.clavent.ui

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.BatchDraft
import dev.clavent.automation.BatchLimits
import dev.clavent.automation.TaskStep
import dev.clavent.automation.TaskTemplate
import dev.clavent.automation.TemplateStore
import dev.clavent.automation.buildBatchPrompt
import dev.clavent.automation.fillIn
import dev.clavent.automation.fillInFields
import dev.clavent.automation.validTemplate
import dev.clavent.budget.ui.MoneyGo
import dev.clavent.budget.ui.MoneyHeadline
import dev.clavent.budget.ui.MoneyNote
import dev.clavent.budget.ui.MoneySection
import dev.clavent.budget.ui.MoneyText
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.SayField
import dev.clavent.ui.theme.Space

private const val MAX_FILL_FIELDS = 12
private const val LEAST_STEPS = 2

/** One request done for every line of a list; the first one is shown as it will be asked. */
@Composable
internal fun BatchForm(
    onBack: () -> Unit,
    onCreate: (BatchDraft) -> Unit,
) = FormBody(stringResource(R.string.batch_new), onBack) {
    var prompt by remember { mutableStateOf("") }
    var items by remember { mutableStateOf("") }
    var allowed by remember { mutableStateOf(emptyList<String>()) }
    val draft = BatchDraft(suggestTaskName(prompt.replace("{item}", "")), prompt.trim(), items, allowed)
    val lines = draft.items()
    MoneyHeadline(stringResource(R.string.batch_head))
    SayField(prompt, { prompt = it.take(BatchLimits.MAX_PROMPT_CHARS) }, stringResource(R.string.batch_prompt), lines = 2, most = 8)
    MoneyNote(stringResource(R.string.batch_prompt_hint))
    SayField(items, { items = it }, stringResource(R.string.batch_items), Modifier.padding(top = Space.lg), lines = 5, most = 12)
    MoneyNote(stringResource(R.string.batch_items_hint, BatchLimits.MAX_ITEMS))
    if (prompt.isNotBlank() && lines.isNotEmpty()) {
        MoneySection(stringResource(R.string.batch_first)) { MoneyText(buildBatchPrompt(prompt.trim(), lines.first())) }
    }
    ToolsLine(allowed, Modifier.padding(top = Space.lg)) { allowed = it }
    val count = lines.size.coerceAtLeast(1)
    CpButton(pluralStringResource(R.plurals.batch_go, count, count), { onCreate(draft) }, Modifier.padding(top = Space.xl), enabled = draft.valid())
}

/** What the blanks of a job are this time; the request reads itself back as they are filled. */
@Composable
internal fun FillForm(
    task: AgentTask,
    onBack: () -> Unit,
    onRun: (AgentTask) -> Unit,
) = FormBody(task.name, onBack) {
    val fields = remember(task.prompt) { fillInFields(task.prompt).take(MAX_FILL_FIELDS) }
    val values = remember(task.prompt) { mutableStateMapOf<String, String>() }
    val request = fillIn(task.prompt, values.filterValues { it.isNotBlank() })
    MoneyHeadline(stringResource(R.string.task_fill_title))
    MoneyText(request, Modifier.padding(bottom = Space.lg))
    fields.forEach { name -> SayField(values[name].orEmpty(), { values[name] = it }, name, Modifier.padding(bottom = Space.sm)) }
    CpButton(
        stringResource(R.string.task_fill_run),
        { onRun(task.copy(id = FILL_ID + System.currentTimeMillis(), prompt = request, enabled = false)) },
        Modifier.padding(top = Space.md),
        enabled = fields.all { !values[it].isNullOrBlank() },
    )
}

/** [step] asking for [prompt]; its name follows the request unless it was given one of its own. */
internal fun renamed(
    step: TaskStep,
    prompt: String,
): TaskStep {
    val own = step.name.isNotBlank() && step.name != suggestTaskName(step.prompt)
    return step.copy(name = if (own) step.name else suggestTaskName(prompt), prompt = prompt)
}

/** A job of several steps, each going on from what the one before it found. */
@Composable
internal fun StepsForm(
    initial: TaskTemplate,
    onBack: () -> Unit,
    onSave: (TaskTemplate) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    val steps = remember { mutableStateListOf<TaskStep>().apply { addAll(initial.steps) } }
    var allowed by remember { mutableStateOf(initial.allowedTools) }
    val draft =
        initial.copy(
            name = name.trim().ifBlank { suggestTaskName(steps.firstOrNull()?.prompt.orEmpty()) },
            steps = steps.map { it.copy(name = it.name.trim(), prompt = it.prompt.trim()) },
            allowedTools = allowed,
        )
    FormBody(draft.name.ifBlank { stringResource(R.string.tpl_new) }, onBack) {
        MoneyHeadline(stringResource(R.string.tpl_head))
        steps.forEachIndexed { i, step ->
            Row(Modifier.fillMaxWidth().padding(top = Space.md), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.tpl_step, i + 1),
                    Modifier.weight(1f).padding(vertical = Space.sm),
                    style = MaterialTheme.typography.titleSmall,
                    color = Cp.colors.labelSecondary,
                )
                if (steps.size > LEAST_STEPS) {
                    CpIconButton(CpIcons.Trash, stringResource(R.string.tpl_delete), { steps.removeAt(i) }, tint = Cp.colors.labelTertiary)
                }
            }
            SayField(step.prompt, { steps[i] = renamed(step, it) }, stringResource(R.string.tpl_step_prompt), lines = 2, most = 8)
        }
        if (steps.size < TemplateStore.MAX_STEPS) MoneyGo(stringResource(R.string.tpl_add_step), Modifier) { steps.add(TaskStep("", "")) }
        SayField(name, { name = it }, stringResource(R.string.mcp_name), Modifier.padding(top = Space.md), most = 1)
        ToolsLine(allowed, Modifier.padding(top = Space.lg)) { allowed = it }
        val ready = draft.name.isNotBlank() && validTemplate(draft)
        CpButton(stringResource(R.string.save), { onSave(draft) }, Modifier.padding(top = Space.xl), enabled = ready)
        if (!ready) MoneyNote(stringResource(R.string.tpl_invalid))
    }
}
