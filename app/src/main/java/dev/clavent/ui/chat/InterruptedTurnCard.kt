package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.StreamEvent
import dev.clavent.chat.TurnCheckpoint
import dev.clavent.chat.turnCheckpoint
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

/** P0-05: the open chat's parked turn, under the last user message; nothing while no turn is parked. */
@Composable
internal fun OpenInterruptedTurn(app: ClaventApp) {
    val interrupted by app.chat.interruptedTurn.collectAsState()
    if (interrupted == null) return
    val id = interrupted?.sessionId
    val store = app.chat.turnInFlight
    var until by remember(interrupted) { androidx.compose.runtime.mutableLongStateOf(id?.let { store.find(it)?.deferredUntil } ?: 0L) }
    if (until > System.currentTimeMillis()) {
        androidx.compose.runtime.LaunchedEffect(id, until) {
            kotlinx.coroutines.delay((until - System.currentTimeMillis()).coerceAtLeast(0L))
            until = 0L
        }
        return
    }
    val items by app.chat.items.collectAsState()
    val run by app.chat.current.collectAsState()
    val steps by run.steps.collectAsState()
    InterruptedTurnCard(steps, remember(items) { turnCheckpoint(items) }) { app.chat.continueInterrupted() }
    if (id != null) {
        CpChip(stringResource(R.string.turn_later), onClick = {
            val deadline = System.currentTimeMillis() + 3_600_000L
            if (store.defer(id, deadline) || store.find(id) == null) until = deadline
        })
    }
}

/** Where the interrupted work stands (its task list, what the tools returned) and the one action that goes on. */
@Composable
internal fun InterruptedTurnCard(
    steps: StreamEvent.Steps?,
    point: TurnCheckpoint,
    onContinue: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(bottom = Space.xs), verticalArrangement = Arrangement.spacedBy(Space.xs)) {
        if (steps != null) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(Radius.md)
                    .background(Cp.colors.codeBlock)
                    .padding(horizontal = Space.md, vertical = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.xs),
            ) {
                Text(
                    stringResource(R.string.field_interrupted, steps.done, steps.total),
                    style = MaterialTheme.typography.labelLarge,
                    color = Cp.colors.labelPrimary,
                )
                StepList(steps.items)
            }
        }
        if (!point.empty) {
            Text(
                stringResource(R.string.field_checkpoint, point.returned, point.failed, point.unknown),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelSecondary,
            )
        }
        CpChip(stringResource(R.string.engine_continue_action), onClick = onContinue)
    }
}
