package dev.clavent.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.Trigger
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.CpSwitch
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

/** A name from the request: its first four words, first letter upper-case, at most 32 characters. */
internal fun suggestTaskName(prompt: String): String {
    val words = prompt.trim().trimEnd('.', '!', '?', ',', ';', ':').split(Regex("\\s+")).filter { it.isNotBlank() }
    if (words.isEmpty()) return ""
    val name = words.take(4).joinToString(" ").trimEnd('.', '!', '?', ',', ';', ':').take(32).trim()
    return name.replaceFirstChar { it.uppercase() }
}

private const val DEFAULT_TIME = "08:00"
private const val DEFAULT_MINUTES = 60
private const val ONCE_HOUR = 9

private val TIMED_TYPES = setOf("once", "interval", "daily", "weekly")

/** One-time trigger moment for a task being edited: its saved moment, or tomorrow morning for a new one. */
private fun initialOnceAt(initial: AgentTask): java.time.LocalDateTime =
    Trigger.parseAt(initial.trigger.at) ?: java.time.LocalDate.now().plusDays(1).atTime(ONCE_HOUR, 0)

// Editable state of one task: a plain holder created once per opening so sections stay small.
// The task build() saves is exactly the one the old editor saved.
internal class TaskEditorState(val initial: AgentTask) {
    var name by mutableStateOf(initial.name)

    // The name follows the request until the user types one of their own.
    var nameTouched by mutableStateOf(initial.name.isNotBlank())
    var delivery by mutableStateOf(initial.deliver)
    var prompt by mutableStateOf(initial.prompt)
    var remindOnly by mutableStateOf(initial.remindOnly)
    var type by mutableStateOf(if (initial.remindOnly) "once" else initial.trigger.type)
    var time by mutableStateOf(initial.trigger.time ?: DEFAULT_TIME)

    // A new weekly trigger starts with no day: the user picks them (today's day was a silent default).
    var days by mutableStateOf(initial.trigger.days ?: emptyList())
    var minutes by mutableStateOf(initial.trigger.minutes ?: DEFAULT_MINUTES)
    var pkg by mutableStateOf(initial.trigger.packageName)
    var contains by mutableStateOf(initial.trigger.contains.orEmpty())
    var eventKind by mutableStateOf(initial.trigger.eventKind ?: dev.clavent.automation.EventKinds.NOTIFICATION)

    private val onceAt = initialOnceAt(initial)
    var date by mutableStateOf(onceAt.toLocalDate())
    var onceTime by mutableStateOf(dev.clavent.notify.QuietHours.format(onceAt.hour, onceAt.minute))
    var condition by mutableStateOf(initial.condition.orEmpty())
    var allowed by mutableStateOf(initial.allowedTools)
    var idleOnly by mutableStateOf(initial.idleOnly)
    var enabled by mutableStateOf(initial.enabled)
    var advanced by mutableStateOf(initial.condition != null || initial.idleOnly)
    val budget = TaskBudgetEditorState(initial)

    // Which picker is open: "date", "time", "onceTime", "app" or null.
    var picker by mutableStateOf<String?>(null)

    val trigger: Trigger
        get() =
            Trigger(
                type,
                time.takeIf { type == "daily" || type == "weekly" },
                minutes.takeIf { type == "interval" },
                pkg.takeIf { type == "notification" || type == "event" },
                contains.ifBlank { null }.takeIf { type == "notification" || type == "event" },
                "$date $onceTime".takeIf { type == "once" },
                days.sorted().takeIf { type == "weekly" },
                eventKind.takeIf { type == "event" },
            )
    val error: Int? get() = trigger.problem()
    val timed: Boolean get() = type in TIMED_TYPES
    val finalName: String get() = name.trim().ifBlank { suggestTaskName(prompt) }
    val canSave: Boolean get() = finalName.isNotBlank() && prompt.isNotBlank() && error == null && budget.valid

    fun onPromptChange(value: String) {
        prompt = value
        if (!nameTouched) name = suggestTaskName(value)
    }

    fun onNameChange(value: String) {
        name = value
        nameTouched = value.isNotBlank()
    }

    fun build(): AgentTask {
        // A saved one-shot task is armed again (a finished one fires anew at its new time).
        val once = type == "once"
        return initial.copy(
            name = finalName,
            deliver = delivery,
            prompt = prompt.trim(),
            trigger = trigger,
            remindOnly = once && remindOnly,
            condition = condition.trim().ifBlank { null }.takeIf { !remindOnly },
            allowedTools = if (remindOnly) emptyList() else allowed,
            idleOnly = idleOnly && timed,
            lastRunAt = if (once) 0 else initial.lastRunAt,
            enabled = if (once) true else enabled,
            budget = budget.wakeBudget ?: initial.budget,
            expiresAt = budget.expiresAt,
        )
    }
}

/**
 * Daily and weekly jobs open as a sentence. The full editor shares the same state and save path. [recentRuns] is this task's run history (newest first),
 * supplied by the Automation screen from the same store the queue section reads.
 */
@Composable
internal fun TaskEditorPage(
    initial: AgentTask,
    title: Int,
    onDismiss: () -> Unit,
    onSave: (AgentTask) -> Unit,
    recentRuns: List<QueuedTaskRun> = emptyList(),
    onRun: (() -> Unit)? = null,
    onToggle: ((Boolean) -> Unit)? = null,
) {
    DialogSheet(onDismiss) {
        TaskEditorContent(initial, title, recentRuns, onDismiss, onSave, onRun, onToggle)
    }
}

@Composable
private fun DialogSheet(
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = androidx.compose.ui.window.DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) { content() }
    }
}

/** The editor body without its dialog host, so screenshot tests can render the page itself. */
@Composable
internal fun TaskEditorContent(
    initial: AgentTask,
    title: Int,
    recentRuns: List<QueuedTaskRun>,
    onDismiss: () -> Unit,
    onSave: (AgentTask) -> Unit,
    onRun: (() -> Unit)? = null,
    onToggle: ((Boolean) -> Unit)? = null,
) {
    val state = remember { TaskEditorState(initial) }
    var simple by remember { mutableStateOf(state.type in listOf("daily", "weekly") && state.error == null) }
    val hasRecent = recentRuns.isNotEmpty() || initial.lastRunAt > 0
    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        EditorHeader(state, stringResource(title), onDismiss, simple)
        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState())
                .padding(horizontal = Space.page, vertical = Space.sm),
            verticalArrangement = Arrangement.spacedBy(Space.xs),
        ) {
            if (simple) {
                JobSentence(state, recentRuns, onSave, onRun, onToggle) { simple = false }
                return@Column
            }
            TriggerSection(state, last = false)
            if (!state.remindOnly || state.timed) ConditionSection(state, last = false)
            StepsSection(state, last = false)
            BudgetSection(state, last = !hasRecent)
            if (hasRecent) RecentRunsSection(recentRuns, initial, last = true)
        }
        if (!simple) EditorBottomBar(state.canSave, onDismiss) { onSave(state.build()) }
    }
    EditorPickers(state)
}

@Composable
private fun EditorPickers(state: TaskEditorState) {
    when (state.picker) {
        "date" -> DatePick(state.date, { state.date = it }) { state.picker = null }
        "time" -> TimePick(state.time, { state.time = it }) { state.picker = null }
        "onceTime" -> TimePick(state.onceTime, { state.onceTime = it }) { state.picker = null }
        "app" -> AppPicker({ state.pkg = it }) { state.picker = null }
        "quietFrom" ->
            TimePick(state.budget.quietFrom, { state.budget.quietFrom = it }) { state.budget.picker = null }
        "quietTo" ->
            TimePick(state.budget.quietTo, { state.budget.quietTo = it }) { state.budget.picker = null }
        "expiryDate" ->
            DatePick(state.budget.expiryDate, { state.budget.expiryDate = it }) { state.budget.picker = null }
        "expiryTime" ->
            TimePick(state.budget.expiryTime, { state.budget.expiryTime = it }) { state.budget.picker = null }
    }
}

@Composable
private fun EditorHeader(
    state: TaskEditorState,
    fallbackTitle: String,
    onBack: () -> Unit,
    simple: Boolean,
) {
    val c = Cp.colors
    Row(
        Modifier.fillMaxWidth().padding(horizontal = Space.xs, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        CpIconButton(CpIcons.ArrowBack, stringResource(R.string.back), onBack, tint = c.labelPrimary)
        Text(
            state.finalName.ifBlank { fallbackTitle },
            Modifier.weight(1f).padding(horizontal = Space.xs),
            style = MaterialTheme.typography.titleMedium,
            color = c.labelPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (!simple && state.type != "once") {
            val label = stringResource(R.string.auto_enabled_for, state.finalName.ifBlank { fallbackTitle })
            CpSwitch(
                checked = state.enabled,
                onCheckedChange = { state.enabled = it },
                modifier = Modifier.semantics { contentDescription = label },
            )
        }
    }
}

@Composable
private fun EditorBottomBar(
    canSave: Boolean,
    onCancel: () -> Unit,
    onSave: () -> Unit,
) {
    Column(Modifier.fillMaxWidth()) {
        HorizontalDivider(thickness = dev.clavent.ui.theme.Hairline, color = Cp.colors.border)
        Row(
            Modifier.fillMaxWidth().padding(Space.page),
            horizontalArrangement = Arrangement.spacedBy(Space.md),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CpButton(stringResource(R.string.dialog_cancel), onCancel, Modifier.weight(1f), primary = false)
            CpButton(stringResource(R.string.save), onSave, Modifier.weight(1f), enabled = canSave)
        }
    }
}

@Composable
internal fun TriggerTile(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val c = Cp.colors
    Row(
        Modifier.clip(Radius.md).background(if (selected) c.accentSoft else c.bgLayer1)
            .clickable(role = Role.RadioButton, onClick = onClick).padding(horizontal = Space.md, vertical = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        Icon(icon, null, Modifier.size(Space.lg + Space.xxs), tint = if (selected) c.accent else c.labelTertiary)
        Text(label, style = MaterialTheme.typography.bodyMedium, color = if (selected) c.accentText else c.labelPrimary)
    }
}
