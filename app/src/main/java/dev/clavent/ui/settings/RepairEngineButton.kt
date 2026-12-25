package dev.clavent.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.launch

/**
 * E7 "Repair engine" (spec 2026-11-28-engine-recovery-design): reinstalls the engine and starts it again; then [onDone]
 * (the caller re-probes). Off while a task runs (its engine uses the same files) or a chat turn is running.
 */
@Composable
fun RepairEngineButton(
    app: ClaventApp,
    onDone: () -> Unit = {},
) {
    val running by app.tasks.running.collectAsState()
    // A chat turn would be cut off too.
    val chatBusy by app.chat.busy.collectAsState()
    var working by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Column {
        DiagGo(stringResource(if (working) R.string.engine_repairing else R.string.engine_repair), enabled = !working && running == null && !chatBusy) {
            working = true
            scope.launch {
                runCatching { app.repairEngine() }
                // The next client() unpacks afresh; starting it here shows the result at once.
                runCatching { app.dshEngine.client() }
                working = false
                onDone()
            }
        }
        if (running != null) {
            Text(stringResource(R.string.engine_repair_wait_task), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
        }
    }
}

/** A thing to do, written in iris; dim while it cannot be done. */
@Composable
internal fun DiagGo(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    color: Color = Cp.colors.accentText,
    onClick: () -> Unit,
) {
    Text(
        text,
        modifier.clickable(enabled = enabled, role = Role.Button, onClick = onClick).heightIn(min = Space.touch).wrapContentHeight(),
        style = MaterialTheme.typography.labelLarge,
        color = if (enabled) color else Cp.colors.labelTertiary,
    )
}
