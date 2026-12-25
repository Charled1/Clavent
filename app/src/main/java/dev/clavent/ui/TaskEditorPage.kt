package dev.clavent.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.EventKinds
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.Trigger
import dev.clavent.notify.QuietHours
import java.time.LocalDate
import java.time.LocalDateTime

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
private fun initialOnceAt(initial: AgentTask): LocalDateTime = Trigger.parseAt(initial.trigger.at) ?: LocalDate.now().plusDays(1).atTime(ONCE_HOUR, 0)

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
    var eventKind by mutableStateOf(initial.trigger.eventKind ?: EventKinds.NOTIFICATION)

    private val onceAt = initialOnceAt(initial)
    var date by mutableStateOf(onceAt.toLocalDate())
    var onceTime by mutableStateOf(QuietHours.format(onceAt.hour, onceAt.minute))
    var condition by mutableStateOf(initial.condition.orEmpty())
    var allowed by mutableStateOf(initial.allowedTools)
    var idleOnly by mutableStateOf(initial.idleOnly)
    var enabled by mutableStateOf(initial.enabled)
    val budget = TaskBudgetEditorState(initial)

    // Which picker is open: "date", "time", "onceTime", "app", those of the limits, or null.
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

/** A job as one sentence, whatever starts it. [recentRuns] is its run history, newest first. */
@Composable
internal fun TaskEditorContent(
    initial: AgentTask,
    title: Int,
    onDismiss: () -> Unit,
    onSave: (AgentTask) -> Unit,
    recentRuns: List<QueuedTaskRun> = emptyList(),
    onRun: (() -> Unit)? = null,
    onToggle: ((Boolean) -> Unit)? = null,
) {
    val state = remember { TaskEditorState(initial) }
    FormBody(state.finalName.ifBlank { stringResource(title) }, onDismiss) {
        JobSentence(state, recentRuns, onSave, onRun, onToggle)
        EditorPickers(state)
    }
}

@Composable
private fun EditorPickers(state: TaskEditorState) {
    when (state.picker) {
        "date" -> DatePick(state.date, { state.date = it }) { state.picker = null }
        "time" -> TimePick(state.time, { state.time = it }) { state.picker = null }
        "onceTime" -> TimePick(state.onceTime, { state.onceTime = it }) { state.picker = null }
        "app" ->
            AppPickPage({ state.picker = null }, any = stringResource(R.string.task_any_app)) {
                state.pkg = it
                state.picker = null
            }
        "quietFrom" ->
            TimePick(state.budget.quietFrom, { state.budget.quietFrom = it }) { state.picker = null }
        "quietTo" ->
            TimePick(state.budget.quietTo, { state.budget.quietTo = it }) { state.picker = null }
        "expiryDate" ->
            DatePick(state.budget.expiryDate, { state.budget.expiryDate = it }) { state.picker = null }
        "expiryTime" ->
            TimePick(state.budget.expiryTime, { state.budget.expiryTime = it }) { state.picker = null }
    }
}
