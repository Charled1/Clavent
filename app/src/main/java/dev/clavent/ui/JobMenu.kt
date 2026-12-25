package dev.clavent.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import dev.clavent.R
import dev.clavent.automation.AgentTask
import dev.clavent.automation.WakeSkipReason
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons

/** What can be done with a job in the list. */
internal data class JobActions(
    val onEdit: () -> Unit,
    val onRun: () -> Unit,
    val onDelete: () -> Unit,
    val onToggle: (Boolean) -> Unit,
)

@Composable
internal fun JobMenu(actions: JobActions) {
    var open by remember { mutableStateOf(false) }

    @Composable
    fun item(
        text: Int,
        color: Color,
        act: () -> Unit,
    ) = DropdownMenuItem(
        text = { Text(stringResource(text), color = color) },
        onClick = {
            open = false
            act()
        },
    )
    Box {
        CpIconButton(CpIcons.MoreVertical, stringResource(R.string.history_actions), { open = true }, tint = Cp.colors.labelTertiary)
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            item(R.string.auto_edit, Cp.colors.labelPrimary, actions.onEdit)
            item(R.string.auto_run_now, Cp.colors.labelPrimary, actions.onRun)
            item(R.string.remove, Cp.colors.error, actions.onDelete)
        }
    }
}

/** The first line of what the job said last; null when it has never said anything. */
internal fun jobLastText(task: AgentTask): String? = task.lastResult?.lineSequence()?.map { it.trim() }?.firstOrNull { it.isNotEmpty() }

/** Why the last wake did not run, in words; null when the code is absent or unknown. */
internal fun jobSkipRes(code: String?): Int? =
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
