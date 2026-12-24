package dev.clavent.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.ui.theme.SwitchRow

/**
 * B7 master switch ("Ajanın kendi kurduğu işler"): off pauses every agent-created task at once (the
 * tasks stay listed, stamped with the reason; the runner refuses their wakes and task_create). Turning
 * it back on clears that stamp; user tasks are never affected.
 */
@Composable
internal fun AgentJobsSwitchRow(app: ClaventApp) {
    val on by app.settings.agentJobsEnabled.collectAsState()
    SwitchRow(
        stringResource(if (on) R.string.jobs_on else R.string.jobs_off),
        stringResource(R.string.jobs_helper),
        on,
    ) { value ->
        app.settings.setAgentJobsEnabled(value)
        app.tasks.onAgentJobsSwitch(value)
    }
}
