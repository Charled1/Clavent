package dev.clavent.ui

import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskOrigin
import dev.clavent.automation.WakeSkipReason
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/**
 * The Automation screen's task list as Stitch 48 ("Clavent'un hatırlatmaları") groups it: enabled user tasks first,
 * then B3 agent-created tasks in their own section (they stay listed there whatever their switch state, badged
 * "Ajan kurdu" on the card), then paused user tasks — each alphabetical by name. Temporary fill-in copies
 * (AutomationScreen's FILL_ID tasks, never stored for real) stay hidden. Pure over [AgentTask]s and queue runs,
 * so the grouping and the summary-pill numbers are unit-testable without resources or a store.
 */
enum class ReminderGroup { ACTIVE, AGENT, PAUSED }

/** One section of the reminders list: its group and its tasks, in display order. */
data class ReminderSection(
    val group: ReminderGroup,
    val tasks: List<AgentTask>,
)

private const val FILL_TASK_PREFIX = "fill-"

private val byNameThenId: Comparator<AgentTask> =
    compareBy({ it.name.lowercase(Locale.ROOT) }, { it.id })

/** The stored tasks minus the temporary fill-in copies the screen runs tasks with. */
private fun visibleTasks(tasks: List<AgentTask>): List<AgentTask> {
    return tasks.filterNot { it.id.startsWith(FILL_TASK_PREFIX) }
}

/** Visible tasks grouped ACTIVE, AGENT, PAUSED; empty groups are dropped. */
fun reminderSections(tasks: List<AgentTask>): List<ReminderSection> {
    val visible = visibleTasks(tasks)
    val userTasks = visible.filterNot { TaskOrigin.isAgent(it) }
    val agentTasks = visible.filter { TaskOrigin.isAgent(it) }
    return listOf(
        ReminderSection(ReminderGroup.ACTIVE, userTasks.filter { it.enabled }.sortedWith(byNameThenId)),
        ReminderSection(ReminderGroup.AGENT, agentTasks.sortedWith(byNameThenId)),
        ReminderSection(ReminderGroup.PAUSED, userTasks.filterNot { it.enabled }.sortedWith(byNameThenId)),
    ).filter { it.tasks.isNotEmpty() }
}

/** The section header's string resource, or null for the unheaded active group. */
fun reminderSectionHeaderRes(group: ReminderGroup): Int? =
    when (group) {
        ReminderGroup.ACTIVE -> null
        ReminderGroup.AGENT -> R.string.auto_agent_section
        ReminderGroup.PAUSED -> R.string.reminders_paused
    }

/** How many visible tasks are switched on (the summary pill's first number). */
fun reminderActiveCount(tasks: List<AgentTask>): Int = visibleTasks(tasks).count { it.enabled }

/**
 * How many ledger runs were created on [today] in [zone] (the summary pill's "checks today"):
 * counts the durable run queue the screen already shows as history, by creation day.
 */
fun reminderChecksToday(
    runs: List<QueuedTaskRun>,
    today: LocalDate,
    zone: ZoneId = ZoneId.systemDefault(),
): Int = runs.count { Instant.ofEpochMilli(it.createdAt).atZone(zone).toLocalDate() == today }

/** The task's prompt, first non-blank line trimmed; null when the prompt carries no text. */
fun reminderPromptLine(task: AgentTask): String? = firstTextLine(task.prompt)

/** The task's free-text condition, trimmed; null when it has none. */
fun reminderConditionText(task: AgentTask): String? = task.condition?.trim()?.takeIf { it.isNotEmpty() }

/** The first line of the last run's result, trimmed; null when the task has never produced one. */
fun reminderLastText(task: AgentTask): String? = task.lastResult?.let { firstTextLine(it) }

/** The localized string for a stored B2 skip-reason code; null when the code is absent or unknown. */
fun reminderSkipReasonRes(code: String?): Int? =
    when (WakeSkipReason.fromCode(code)) {
        WakeSkipReason.RUNS -> R.string.wake_skip_budget_runs
        WakeSkipReason.ALARMS -> R.string.wake_skip_budget_alarms
        WakeSkipReason.MIN_GAP -> R.string.wake_skip_min_gap
        WakeSkipReason.QUIET -> R.string.wake_skip_quiet
        WakeSkipReason.BATTERY -> R.string.wake_skip_battery
        WakeSkipReason.SCREEN_OFF -> R.string.wake_skip_screen_off
        WakeSkipReason.EXPIRED -> R.string.wake_skip_expired
        WakeSkipReason.AGENT_JOBS_OFF -> R.string.wake_skip_agent_jobs_off
        WakeSkipReason.AUTO_PAUSED -> R.string.wake_skip_auto_paused
        null -> null
    }

private fun firstTextLine(text: String): String? {
    return text.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
}
