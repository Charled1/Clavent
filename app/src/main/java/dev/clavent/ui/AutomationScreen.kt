package dev.clavent.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.BatchDraft
import dev.clavent.automation.TaskRunState
import dev.clavent.automation.TaskStep
import dev.clavent.automation.TaskTemplate
import dev.clavent.automation.TaskToolSelection
import dev.clavent.automation.TemplateStore
import dev.clavent.automation.Trigger
import dev.clavent.automation.fillIn
import dev.clavent.automation.fillInFields
import dev.clavent.automation.validTemplate
import dev.clavent.ui.theme.ActionRow
import dev.clavent.ui.theme.CardNote
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.GroupCard
import dev.clavent.ui.theme.GroupRow
import dev.clavent.ui.theme.PageNote
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.RowDivider
import dev.clavent.ui.theme.RowIcon
import dev.clavent.ui.theme.RowText
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateRow
import java.util.UUID

/** Id prefix of the temporary copy used to run a task with filled-in values (M-5); never stored as a real task. */
private const val FILL_ID = "fill-"

/** How many of this task's latest runs the editor's timeline shows (stitch 23, "Son çalışmalar"). */
internal const val EDITOR_RECENT_RUNS = 14

/** The job sheet shares the existing editors, run actions and scheduler (ADR-0011). */
@Composable
fun AutomationScreen(
    app: ClaventApp,
    onBack: () -> Unit,
) {
    val tasks by app.tasks.tasks.collectAsState()
    val running by app.tasks.running.collectAsState()
    val runHistory by app.tasks.runHistory.collectAsState()
    val queueError by app.tasks.queueError.collectAsState()
    val taskStoreNotice by app.tasks.taskStoreNotice.collectAsState()
    val templateStoreNotice by app.tasks.templateStoreNotice.collectAsState()
    // M-6: multi-step templates use the runner's store; local state only triggers recomposition after edits.
    val templateStore = app.tasks.templates
    var templates by remember { mutableStateOf(templateStore.all()) }
    var editingTemplate by remember { mutableStateOf<TaskTemplate?>(null) }
    var deletingTemplate by remember { mutableStateOf<TaskTemplate?>(null) }
    var editing by remember { mutableStateOf<AgentTask?>(null) }
    // A draft handed over by a suggestion card opens the editor once.
    LaunchedEffect(Unit) { app.automationDraft.take()?.let { editing = it } }
    var deleting by remember { mutableStateOf<AgentTask?>(null) }
    var batching by remember { mutableStateOf(false) }
    // M-5: a task with {fill-in} fields asks for values first; the filled copy runs as a temporary task.
    var filling by remember { mutableStateOf<AgentTask?>(null) }
    var queuedFill by remember { mutableStateOf<String?>(null) }
    var runningFill by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { app.tasks.refresh() }
    // Drop the temporary copy once its run starts and ends; the original {field} template stays untouched.
    LaunchedEffect(running) {
        if (queuedFill != null && running == queuedFill) runningFill = queuedFill
        val done = runningFill
        if (done != null && running != done) {
            app.tasks.delete(done)
            runningFill = null
            queuedFill = null
        }
    }

    BackgroundSheet(
        onBack = onBack,
        onNew = { editing = AgentTask(name = "", prompt = "", trigger = Trigger("daily", time = "08:00")) },
        onBatch = { batching = true },
    ) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(Space.lg),
            verticalArrangement = Arrangement.spacedBy(Space.md),
        ) {
            queueError?.let { PageNote(stringResource(it), color = Cp.colors.error) }
            // Report §4.8: a corrupt tasks/templates file is preserved and (when possible) restored — say so once.
            listOfNotNull(taskStoreNotice, templateStoreNotice).forEach { notice ->
                GroupCard {
                    CardNote(
                        stringResource(
                            if (notice.restoredFromBackup) R.string.auto_corrupt_restored else R.string.auto_corrupt_lost,
                            notice.fileName,
                            notice.preservedName,
                        ),
                        color = Cp.colors.error,
                    )
                    RowDivider()
                    ActionRow(stringResource(R.string.auto_corrupt_dismiss), icon = CpIcons.Check) { app.tasks.acknowledgeStoreNotices() }
                }
            }
            val agentEnabled by app.settings.agentJobsEnabled.collectAsState()
            val now by androidx.compose.runtime.produceState(java.time.LocalDateTime.now()) {
                while (true) {
                    value = java.time.LocalDateTime.now()
                    kotlinx.coroutines.delay(30_000)
                }
            }
            val day = remember(tasks, runHistory, now, agentEnabled) { jobDay(tasks, runHistory, now, agentEnabled) }
            JobTable(day, running) { t ->
                ReminderCardActions(
                    onEdit = { editing = t },
                    onRun = { if (fillInFields(t.prompt).isEmpty()) app.tasks.run(t.id) else filling = t },
                    onDelete = { deleting = t },
                    onToggle = { on -> app.tasks.upsert(t.copy(enabled = on)) },
                )
            }
            AgentJobsSwitchRow(app)
            val queued = runHistory.filter { it.state == TaskRunState.QUEUED }
            if (queued.isNotEmpty()) {
                Group(stringResource(R.string.jobs_queue)) {
                    queued.forEachIndexed { i, run ->
                        StateRow(run.request.name, divider = i < queued.lastIndex) {
                            CpButton(stringResource(R.string.queue_cancel), { app.tasks.cancelRun(run.id) }, primary = false)
                        }
                    }
                }
            }
            var history by remember { mutableStateOf(false) }
            if (runHistory.isNotEmpty()) {
                dev.clavent.budget.ui.MoneyGo(stringResource(R.string.jd_history), Modifier) { history = !history }
                if (history) JobHistory(runHistory) { app.tasks.retryRun(it) }
            }
            var showTemplates by remember { mutableStateOf(false) }
            dev.clavent.budget.ui.MoneyGo(stringResource(R.string.auto_templates), Modifier) {
                showTemplates = !showTemplates
            }
            if (showTemplates) {
                // Starters first, then the multi-step templates (M-6): both open their editor before anything is saved.
                Group(stringResource(R.string.auto_starters), footer = stringResource(R.string.auto_ask_claude)) {
                    EXAMPLES.forEachIndexed { i, ex ->
                        val name = stringResource(ex.name)
                        val prompt = stringResource(ex.prompt)
                        val trigger = ex.contains?.let { ex.trigger.copy(contains = stringResource(it)) } ?: ex.trigger
                        StarterRow(name, trigger, added = tasks.any { it.name == name }, divider = i < EXAMPLES.lastIndex) {
                            editing = AgentTask(name = name, prompt = prompt, trigger = trigger)
                        }
                    }
                }
                Group(stringResource(R.string.tpl_section)) {
                    val tryName = stringResource(R.string.tpl_try_name)
                    val sortedTpls = templates.sortedBy { it.name.lowercase() }
                    sortedTpls.forEach { t ->
                        TaskTemplateRow(
                            t,
                            divider = true,
                            onRun = { app.tasks.enqueueTemplate(t) },
                            onTry = {
                                val trial =
                                    dev.clavent.automation.TemplateTry.of(
                                        t,
                                    ) { it in dev.clavent.mcp.McpHandler.readOnlyNames }
                                app.tasks.enqueueTemplate(trial.copy(name = tryName.format(t.name)))
                            },
                            onEdit = { editingTemplate = t },
                            onDelete = { deletingTemplate = t },
                        )
                    }
                    ActionRow(stringResource(R.string.tpl_new)) {
                        editingTemplate =
                            TaskTemplate(
                                id = UUID.randomUUID().toString().take(8), name = "",
                                steps = listOf(TaskStep("", ""), TaskStep("", "")),
                            )
                    }
                }
            }
        }
    }

    val approvals by app.approvals.pending.collectAsState()
    SharedApproval(approvals.firstOrNull(), app.approvals, dialog = true)
    if (batching) {
        BatchDialog(onDismiss = { batching = false }, onCreate = { draft ->
            app.tasks.enqueueBatch(draft.name, draft.prompt, draft.items(), draft.allowedTools)
            batching = false
        })
    }
    editing?.let { t ->
        val saved = tasks.firstOrNull { it.id == t.id }
        TaskEditorPage(
            onRun = saved?.let { job ->
                {
                    editing = null
                    if (fillInFields(job.prompt).isEmpty()) app.tasks.run(job.id) else filling = job
                }
            },
            onToggle = saved?.let { job ->
                { enabled -> app.tasks.upsert(job.copy(enabled = enabled)); editing = null }
            },
            initial = t,
            title = taskDialogTitle(t, app.tasks.tasks.value),
            onDismiss = { editing = null },
            onSave = {
                app.tasks.upsert(it)
                editing = null
            },
            recentRuns = runHistory.filter { it.taskId == t.id }.take(EDITOR_RECENT_RUNS),
        )
    }
    filling?.let { t ->
        FillInDialog(t, onDismiss = { filling = null }, onRun = { tmp ->
            app.tasks.upsert(tmp)
            queuedFill = tmp.id
            app.tasks.run(tmp.id)
            filling = null
        })
    }
    deleting?.let { t ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.auto_delete_q)) },
            text = { Text(t.name) },
            confirmButton = {
                TextButton(onClick = {
                    app.tasks.delete(t.id)
                    deleting = null
                }) { Text(stringResource(R.string.remove), color = Cp.colors.error) }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
    editingTemplate?.let { t ->
        TemplateDialog(t, onDismiss = { editingTemplate = null }, onSave = { saved ->
            templateStore.upsert(saved)
            templates = templateStore.all()
            editingTemplate = null
        })
    }
    deletingTemplate?.let { t ->
        AlertDialog(
            onDismissRequest = { deletingTemplate = null },
            title = { Text(stringResource(R.string.auto_delete_q)) },
            text = { Text(t.name) },
            confirmButton = {
                TextButton(onClick = {
                    templateStore.delete(t.id)
                    templates = templateStore.all()
                    deletingTemplate = null
                }) { Text(stringResource(R.string.tpl_delete), color = Cp.colors.error) }
            },
            dismissButton = { TextButton(onClick = { deletingTemplate = null }) { Text(stringResource(R.string.dialog_cancel)) } },
        )
    }
}

@Composable
private fun BatchDialog(
    onDismiss: () -> Unit,
    onCreate: (BatchDraft) -> Unit,
) {
    var name by remember { mutableStateOf("") }
    var prompt by remember { mutableStateOf("") }
    var items by remember { mutableStateOf("") }
    var allowedTools by remember { mutableStateOf(emptyList<String>()) }
    val draft = BatchDraft(name.trim(), prompt.trim(), items, allowedTools)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.batch_new)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.mcp_name)) }, singleLine = true)
                OutlinedTextField(
                    prompt,
                    { prompt = it.take(dev.clavent.automation.BatchLimits.MAX_PROMPT_CHARS) },
                    label = { Text(stringResource(R.string.batch_prompt)) },
                    supportingText = { Text(stringResource(R.string.batch_prompt_hint)) },
                    minLines = 3,
                )
                OutlinedTextField(
                    items,
                    { items = it },
                    label = { Text(stringResource(R.string.batch_items)) },
                    supportingText = { Text(stringResource(R.string.batch_items_hint, dev.clavent.automation.BatchLimits.MAX_ITEMS)) },
                    minLines = 5,
                )
                Text(stringResource(R.string.task_allowed_tools), style = MaterialTheme.typography.labelLarge)
                ToolChips(allowedTools) { allowedTools = it }
            }
        },
        confirmButton = {
            TextButton(enabled = draft.valid(), onClick = { onCreate(draft) }) { Text(stringResource(R.string.batch_create)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

/** Ask for a task's {fill-in} values before running it (M-5). At most the first 12 fields are shown. */
@Composable
private fun FillInDialog(
    task: AgentTask,
    onDismiss: () -> Unit,
    onRun: (AgentTask) -> Unit,
) {
    val fields = remember(task.prompt) { fillInFields(task.prompt).take(12) }
    val values = remember(task.prompt) { mutableStateMapOf<String, String>() }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.task_fill_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                Text(stringResource(R.string.task_fill_hint), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
                fields.forEach { name ->
                    OutlinedTextField(
                        values[name].orEmpty(),
                        { values[name] = it },
                        label = { Text(name) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                onRun(task.copy(id = FILL_ID + System.currentTimeMillis(), prompt = fillIn(task.prompt, values), enabled = false))
            }) { Text(stringResource(R.string.task_fill_run)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

internal fun triggerIcon(t: Trigger) =
    when (t.type) {
        "daily", "weekly" -> CpIcons.Clock
        "interval" -> CpIcons.Refresh
        "notification", "event" -> CpIcons.Bell
        else -> CpIcons.Play
    }

/** One multi-step template: name + step count, with run / edit / delete in the overflow menu (M-6). */
@Composable
private fun TaskTemplateRow(
    t: TaskTemplate,
    divider: Boolean,
    onRun: () -> Unit,
    onTry: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(onClickLabel = stringResource(R.string.auto_edit), onClick = onEdit)
            .padding(start = Space.lg, end = Space.xs, top = Space.sm, bottom = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.md),
    ) {
        RowIcon(CpIcons.ListChecks)
        RowText(t.name, androidx.compose.ui.res.pluralStringResource(R.plurals.steps, t.steps.size, t.steps.size), Modifier.weight(1f))
        Box {
            CpIconButton(CpIcons.MoreVertical, stringResource(R.string.history_actions), { menu = true }, tint = Cp.colors.labelTertiary)
            DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.tpl_run_now)) }, onClick = {
                    menu = false
                    onRun()
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.tpl_try)) }, onClick = {
                    menu = false
                    onTry()
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.auto_edit)) }, onClick = {
                    menu = false
                    onEdit()
                })
                DropdownMenuItem(text = { Text(stringResource(R.string.tpl_delete), color = Cp.colors.error) }, onClick = {
                    menu = false
                    onDelete()
                })
            }
        }
    }
    if (divider) RowDivider()
}

/** Editor for a multi-step template. Invalid input is reported here instead of closing the dialog (M-6). */
@Composable
private fun TemplateDialog(
    initial: TaskTemplate,
    onDismiss: () -> Unit,
    onSave: (TaskTemplate) -> Unit,
) {
    var name by remember { mutableStateOf(initial.name) }
    val steps = remember { mutableStateListOf<TaskStep>().apply { addAll(initial.steps) } }
    var allowedTools by remember { mutableStateOf(initial.allowedTools) }
    var showError by remember { mutableStateOf(false) }
    val draft =
        TaskTemplate(
            initial.id,
            name.trim(),
            steps.map {
                it.copy(name = it.name.trim(), prompt = it.prompt.trim())
            },
            allowedTools,
        )
    val valid = name.isNotBlank() && validTemplate(draft)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(if (initial.name.isBlank()) R.string.tpl_new else R.string.auto_edit)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
                OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.mcp_name)) }, singleLine = true)
                Text(stringResource(R.string.task_allowed_tools), style = MaterialTheme.typography.labelLarge)
                ToolChips(allowedTools) { allowedTools = it }
                steps.forEachIndexed { i, step ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                        OutlinedTextField(
                            step.name,
                            { steps[i] = step.copy(name = it) },
                            label = { Text(stringResource(R.string.tpl_step_name)) },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        CpIconButton(CpIcons.Trash, stringResource(R.string.tpl_delete), { steps.removeAt(i) }, tint = Cp.colors.error)
                    }
                    OutlinedTextField(
                        step.prompt,
                        { steps[i] = step.copy(prompt = it) },
                        label = { Text(stringResource(R.string.tpl_step_prompt)) },
                        minLines = 3,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                TextButton(onClick = { steps.add(TaskStep("", "")) }, enabled = steps.size < TemplateStore.MAX_STEPS) {
                    Text(stringResource(R.string.tpl_add_step))
                }
                if (showError) {
                    Text(
                        stringResource(R.string.tpl_invalid),
                        color = Cp.colors.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (valid) onSave(draft) else showError = true }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.dialog_close)) } },
    )
}

/** A starter task: name and schedule; [added] once the list already has it. */
@Composable
private fun StarterRow(
    name: String,
    trigger: Trigger,
    added: Boolean,
    divider: Boolean,
    onClick: () -> Unit,
) {
    val context = LocalContext.current
    GroupRow(
        name,
        trigger.describe { id, args -> context.getString(id, *args.toTypedArray()) },
        icon = triggerIcon(trigger),
        onClick = if (added) null else onClick,
        divider = divider,
    ) {
        Icon(
            if (added) CpIcons.Check else CpIcons.Plus,
            if (added) stringResource(R.string.auto_starter_added) else null,
            Modifier.size(20.dp),
            tint = if (added) Cp.colors.success else Cp.colors.accentText,
        )
    }
}

/** "New task" until the task is in the list: a draft from "Save as task" already has a name (B.7). */
internal fun taskDialogTitle(
    task: AgentTask,
    saved: List<AgentTask>,
): Int = if (saved.any { it.id == task.id }) R.string.auto_edit else R.string.auto_new

@Composable
internal fun intervalLabel(m: Int): String {
    val res = LocalContext.current.resources
    return if (m % 60 == 0) {
        res.getQuantityString(R.plurals.interval_hours, m / 60, m / 60)
    } else {
        res.getQuantityString(R.plurals.interval_minutes, m, m)
    }
}

@Composable
internal fun PickRow(
    label: String,
    value: String,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = Space.touch).clip(Radius.md).clickable(onClick = onClick).padding(horizontal = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Text(value, color = Cp.colors.accentText)
    }
}

@Composable
internal fun SwitchLine(
    title: String,
    desc: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            desc?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary) }
        }
        CpSwitch(checked = checked, onCheckedChange = onChange)
    }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun DatePick(
    value: java.time.LocalDate,
    onPick: (java.time.LocalDate) -> Unit,
    onDone: () -> Unit,
) {
    // The picker works in UTC midnight millis; converting through UTC keeps the chosen calendar day.
    val utc = java.time.ZoneOffset.UTC
    val state = androidx.compose.material3.rememberDatePickerState(value.atStartOfDay(utc).toInstant().toEpochMilli())
    androidx.compose.material3.DatePickerDialog(
        onDismissRequest = onDone,
        confirmButton = {
            TextButton(onClick = {
                state.selectedDateMillis?.let { onPick(java.time.Instant.ofEpochMilli(it).atZone(utc).toLocalDate()) }
                onDone()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.dialog_cancel)) } },
    ) { androidx.compose.material3.DatePicker(state) }
}

@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
internal fun TimePick(
    value: String,
    onPick: (String) -> Unit,
    onDone: () -> Unit,
) {
    val (h, m) = dev.clavent.notify.QuietHours.parse(value) ?: (8 to 0)
    val state = androidx.compose.material3.rememberTimePickerState(h, m, is24Hour = true)
    AlertDialog(
        onDismissRequest = onDone,
        text = { androidx.compose.material3.TimePicker(state) },
        confirmButton = {
            TextButton(onClick = {
                onPick(dev.clavent.notify.QuietHours.format(state.hour, state.minute))
                onDone()
            }) { Text(stringResource(R.string.save)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

/** Installed apps to pick a notification source from; "any app" clears it. */
@Composable
internal fun AppPicker(
    onPick: (String?) -> Unit,
    onDone: () -> Unit,
) {
    val ctx = LocalContext.current
    val apps by androidx.compose.runtime.produceState<List<dev.clavent.tools.apps.InstalledApps.App>>(emptyList()) {
        value =
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                dev.clavent.tools.apps.InstalledApps(ctx).launchable()
            }
    }
    var query by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.task_pick_app)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.xs)) {
                OutlinedTextField(query, { query = it }, label = { Text(stringResource(R.string.task_search_apps)) }, singleLine = true)
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    PickRow(stringResource(R.string.task_any_app), "") {
                        onPick(null)
                        onDone()
                    }
                    apps.filter { query.isBlank() || it.label.contains(query, true) }.forEach { a ->
                        PickRow(a.label, "") {
                            onPick(a.packageName)
                            onDone()
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.dialog_cancel)) } },
    )
}

/** A starter task; [contains] is the notification keyword's string resource, when the trigger has one. */
private class Example(val name: Int, val prompt: Int, val trigger: Trigger, val contains: Int? = null)

private val EXAMPLES =
    listOf(
        Example(R.string.tpl_briefing, R.string.tpl_briefing_prompt, Trigger("daily", time = "08:00")),
        Example(R.string.tpl_bills, R.string.tpl_bills_prompt, Trigger("notification"), contains = R.string.tpl_bills_keyword),
        Example(R.string.tpl_battery, R.string.tpl_battery_prompt, Trigger("interval", minutes = 120)),
    )

/** F: the task's allowed tools as chips; a saved tool outside the suggestions stays visible and can be turned off. */
@Composable
internal fun ToolChips(
    allowed: List<String>,
    onChange: (List<String>) -> Unit,
) {
    androidx.compose.foundation.layout.FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        (TaskToolSelection.SUGGESTED + allowed).distinct().forEach { tool ->
            val selected = tool in allowed
            CpFilterChip(
                selected = selected,
                onClick = { onChange(if (selected) allowed - tool else allowed + tool) },
                label = toolName(tool),
                multi = true,
            )
        }
    }
}

/** F: the trigger's problem, right under its fields. */
@Composable
internal fun TriggerError(error: Int?) {
    error?.let { Text(stringResource(it), color = Cp.colors.error, style = MaterialTheme.typography.bodySmall) }
}
