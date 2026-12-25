package dev.clavent.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.TaskOrigin
import dev.clavent.automation.WakeBudget
import dev.clavent.budget.ui.MoneySection
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.SayField
import dev.clavent.ui.theme.SentenceWord
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.WordSentence
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

private const val COUNT_MIN = 0
private const val COUNT_MAX = 9999
private const val PERCENT_MAX = 100
private const val DEFAULT_QUIET_FROM = "22:00"
private const val DEFAULT_QUIET_TO = "08:00"
private const val DEFAULT_EXPIRY_HOUR = 9
private const val DEFAULT_EXPIRY_DAYS = TaskOrigin.AGENT_EXPIRY_DAYS

/** A per-day count typed into the budget fields; null when blank, non-numeric or out of range. */
internal fun parseBudgetCount(
    text: String,
    min: Int,
    max: Int,
): Int? = text.trim().toIntOrNull()?.takeIf { it in min..max }

/** The moment a saved expiry starts the editor from: its own, or a week out for a task without one. */
private fun initialExpiry(initial: AgentTask): LocalDateTime =
    initial.expiresAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalDateTime() }
        ?: LocalDate.now().plusDays(DEFAULT_EXPIRY_DAYS.toLong()).atTime(DEFAULT_EXPIRY_HOUR, 0)

/**
 * Editable wake-budget state of one task (B4): counts as typed text, quiet window, screen-off switch and
 * expiry. The user's own edits apply directly; [wakeBudget] is null while any count is invalid.
 */
internal class TaskBudgetEditorState(initial: AgentTask) {
    var maxRuns by mutableStateOf(initial.budget.maxRunsPerDay.toString())
    var maxAlarms by mutableStateOf(initial.budget.maxAlarmsPerDay.toString())
    var minGap by mutableStateOf(initial.budget.minGapMinutes.toString())
    var batteryFloor by mutableStateOf(initial.budget.batteryFloor.toString())
    var quietEnabled by mutableStateOf(initial.budget.quietFrom != null && initial.budget.quietTo != null)
    var quietFrom by mutableStateOf(initial.budget.quietFrom ?: DEFAULT_QUIET_FROM)
    var quietTo by mutableStateOf(initial.budget.quietTo ?: DEFAULT_QUIET_TO)
    var allowScreenOff by mutableStateOf(initial.budget.allowScreenOff)
    var expiresEnabled by mutableStateOf(initial.expiresAt != null)

    private val expiryStart = initialExpiry(initial)
    var expiryDate by mutableStateOf(expiryStart.toLocalDate())
    var expiryTime by mutableStateOf(dev.clavent.notify.QuietHours.format(expiryStart.hour, expiryStart.minute))

    // Which budget picker is open: "quietFrom", "quietTo", "expiryDate", "expiryTime" or null.

    val wakeBudget: WakeBudget?
        get() {
            val runs = parseBudgetCount(maxRuns, COUNT_MIN, COUNT_MAX)
            val alarms = parseBudgetCount(maxAlarms, COUNT_MIN, COUNT_MAX)
            val gap = parseBudgetCount(minGap, COUNT_MIN, COUNT_MAX)
            val floor = parseBudgetCount(batteryFloor, COUNT_MIN, PERCENT_MAX)
            val countsMissing = runs == null || alarms == null
            val floorMissing = gap == null || floor == null
            return if (countsMissing || floorMissing) {
                null
            } else {
                WakeBudget(
                    maxRunsPerDay = runs!!,
                    maxAlarmsPerDay = alarms!!,
                    minGapMinutes = gap!!,
                    quietFrom = quietFrom.takeIf { quietEnabled },
                    quietTo = quietTo.takeIf { quietEnabled },
                    batteryFloor = floor!!,
                    allowScreenOff = allowScreenOff,
                )
            }
        }

    val expiresAt: Long?
        get() =
            if (!expiresEnabled) {
                null
            } else {
                val (hour, minute) = dev.clavent.notify.QuietHours.parse(expiryTime) ?: (DEFAULT_EXPIRY_HOUR to 0)
                expiryDate.atTime(hour, minute).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
            }

    val valid: Boolean get() = wakeBudget != null
}

/** The limits of a job the agent set up for itself; the user's own jobs have none, so theirs are not shown any. */
@Composable
internal fun JobLimits(state: TaskEditorState) {
    val b = state.budget
    var number by remember { mutableStateOf<Int?>(null) }
    val style = MaterialTheme.typography.bodyLarge

    @Composable
    fun say(
        text: Int,
        vararg words: SentenceWord,
    ) = WordSentence(stringResource(text), words.toList(), style, Modifier.padding(top = Space.md))

    @Composable
    fun word(
        text: String,
        opens: Int,
    ) = SentenceWord(text.ifBlank { stringResource(R.string.jl_blank) }) { number = opens.takeUnless { it == number } }

    @Composable
    fun field(
        opens: Int,
        value: String,
        onChange: (String) -> Unit,
    ) {
        if (number == opens) SayField(value, onChange, stringResource(opens), Modifier.padding(top = Space.sm), most = 1, keyboard = KeyboardOptions(keyboardType = KeyboardType.Number))
    }
    MoneySection(stringResource(R.string.jl_title)) {
        say(R.string.jl_runs, word(b.maxRuns, R.string.task_budget_max_runs), word(b.minGap, R.string.task_budget_min_gap))
        field(R.string.task_budget_max_runs, b.maxRuns) { b.maxRuns = it }
        field(R.string.task_budget_min_gap, b.minGap) { b.minGap = it }
        say(R.string.jl_alarms, word(b.maxAlarms, R.string.task_budget_max_alarms))
        field(R.string.task_budget_max_alarms, b.maxAlarms) { b.maxAlarms = it }
        say(R.string.jl_battery, word(b.batteryFloor, R.string.task_budget_battery))
        field(R.string.task_budget_battery, b.batteryFloor) { b.batteryFloor = it }
        val quiet = SentenceWord(stringResource(if (b.quietEnabled) R.string.jl_rests else R.string.jl_works)) { b.quietEnabled = !b.quietEnabled }
        if (b.quietEnabled) {
            say(R.string.jl_quiet, SentenceWord(b.quietFrom) { state.picker = "quietFrom" }, SentenceWord(b.quietTo) { state.picker = "quietTo" }, quiet)
        } else {
            say(R.string.jl_always, quiet)
        }
        say(R.string.jl_screen, SentenceWord(stringResource(if (b.allowScreenOff) R.string.jl_works_too else R.string.jl_rests)) { b.allowScreenOff = !b.allowScreenOff })
        if (b.expiresEnabled) {
            val ends = SentenceWord(stringResource(R.string.jl_ends)) { b.expiresEnabled = false }
            say(R.string.jl_until, SentenceWord(dayWords(b.expiryDate)) { state.picker = "expiryDate" }, SentenceWord(b.expiryTime) { state.picker = "expiryTime" }, ends)
        } else {
            say(R.string.jl_endless, SentenceWord(stringResource(R.string.jl_no_end)) { b.expiresEnabled = true })
        }
        if (!b.valid) Text(stringResource(R.string.task_budget_invalid), Modifier.padding(top = Space.sm), style = MaterialTheme.typography.bodySmall, color = Cp.colors.warn)
    }
}
