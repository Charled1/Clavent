package dev.clavent.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.TaskOrigin
import dev.clavent.automation.WakeBudget
import dev.clavent.ui.theme.Cp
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
    var picker by mutableStateOf<String?>(null)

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

/** Uyandırma bütçesi: the B2 limits and the B3 expiry, editable by the user directly. */
@Composable
internal fun BudgetSection(
    state: TaskEditorState,
    last: Boolean,
) {
    val budget = state.budget
    TimelineSection(stringResource(R.string.task_section_budget), last) {
        EditorCard {
            BudgetCountField(budget.maxRuns, { budget.maxRuns = it }, R.string.task_budget_max_runs)
            BudgetCountField(budget.maxAlarms, { budget.maxAlarms = it }, R.string.task_budget_max_alarms)
            BudgetCountField(budget.minGap, { budget.minGap = it }, R.string.task_budget_min_gap)
            BudgetCountField(budget.batteryFloor, { budget.batteryFloor = it }, R.string.task_budget_battery)
            SwitchLine(
                stringResource(R.string.quiet_hours),
                stringResource(R.string.task_budget_quiet_desc),
                budget.quietEnabled,
            ) { budget.quietEnabled = it }
            if (budget.quietEnabled) {
                PickRow(stringResource(R.string.quiet_from), budget.quietFrom) { budget.picker = "quietFrom" }
                PickRow(stringResource(R.string.quiet_to), budget.quietTo) { budget.picker = "quietTo" }
            }
            SwitchLine(
                stringResource(R.string.task_budget_screen_off),
                null,
                budget.allowScreenOff,
            ) { budget.allowScreenOff = it }
            SwitchLine(
                stringResource(R.string.task_budget_expiry),
                stringResource(R.string.task_budget_expiry_desc),
                budget.expiresEnabled,
            ) { budget.expiresEnabled = it }
            if (budget.expiresEnabled) {
                PickRow(stringResource(R.string.task_date), budget.expiryDate.toString()) {
                    budget.picker = "expiryDate"
                }
                PickRow(stringResource(R.string.task_time), budget.expiryTime) { budget.picker = "expiryTime" }
            }
            if (!budget.valid) {
                Text(
                    stringResource(R.string.task_budget_invalid),
                    Modifier.fillMaxWidth(),
                    style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                    color = Cp.colors.labelTertiary,
                )
            }
            Text(
                stringResource(R.string.task_time_zone, ZoneId.systemDefault().id),
                style = androidx.compose.material3.MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
    }
}

@Composable
private fun BudgetCountField(
    value: String,
    onChange: (String) -> Unit,
    labelRes: Int,
) {
    OutlinedTextField(
        value,
        onChange,
        Modifier.fillMaxWidth(),
        label = { Text(stringResource(labelRes)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
    )
}
