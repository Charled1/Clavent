package dev.clavent.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.automation.TaskRunState
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.launch

/** A scheduled job at work, in the personal agent's thread: the same words and the same live screen as a job from the chat. */
@Composable
internal fun LiveTask(app: ClaventApp) {
    val runs by app.tasks.runHistory.collectAsState()
    val run = runs.firstOrNull { it.state == TaskRunState.RUNNING } ?: return
    val snapshot by app.jobSteps.state.collectAsState()
    val scope = rememberCoroutineScope()
    val owner = (run.request.chainId ?: run.taskId).replace(Regex("[^A-Za-z0-9-]"), "-")
    val steps = if (snapshot.session.startsWith("auto_" + owner + "_")) snapshot.steps else emptyList()
    val clock = jobClock(running = true)
    val onScreen = liveWindowShown(app)
    Column {
        WorkNowView(
            remember(steps) { workNow(steps, emptyList(), waiting = false) },
            run.startedAt?.let { (clock - it) / MS },
            job = run.request.name,
            screen = if (onScreen) ({ LiveMini(app) }) else null,
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xl)) {
            WorkGo(stringResource(R.string.chat_stop), "live-job-stop", app::stopBackgroundJob)
            if (onScreen) {
                WorkGo(stringResource(R.string.jobs_take), "live-job-take") {
                    app.stopBackgroundJob()
                    scope.launch { app.agentScreen.bringToFront() }
                }
            }
        }
    }
}

private const val MS = 1000L
