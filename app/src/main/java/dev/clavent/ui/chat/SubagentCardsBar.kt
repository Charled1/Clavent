package dev.clavent.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.SubagentCard
import dev.clavent.chat.SubagentState
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space

/**
 * Gece tasarımı C: one card per subagent of the running turn, above the composer. Durdur asks first; a stopped card dims
 * ("durduruldu") while the main task goes on with that agent's partial work.
 */
@Composable
fun SubagentCardsBar(app: ClaventApp) {
    val cards by app.chat.subagents.collectAsState()
    if (cards.isEmpty()) return
    var confirm by remember { mutableStateOf<SubagentCard?>(null) }
    var openTree by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.xs),
        verticalArrangement = Arrangement.spacedBy(Space.xs),
    ) {
        cards.forEach { card -> SubagentRowCard(card, onOpen = { openTree = true }) { confirm = card } }
    }
    // Stitch 33: tapping a card opens the background-agent tree; Durdur still asks first, below.
    if (openTree) AgentTreeDialog(app.chat, onClose = { openTree = false }, limits = app.settings.agentLimits.value)
    confirm?.let { card ->
        AlertDialog(
            onDismissRequest = { confirm = null },
            title = { Text(stringResource(R.string.subagent_stop_title, card.name)) },
            text = { Text(stringResource(R.string.subagent_stop_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirm = null
                    app.chat.stopSubagent(card.id)
                }) { Text(stringResource(R.string.subagent_stop)) }
            },
            dismissButton = { TextButton(onClick = { confirm = null }) { Text(stringResource(R.string.subagent_keep)) } },
        )
    }
}

@Composable
private fun SubagentRowCard(
    card: SubagentCard,
    onOpen: () -> Unit,
    onStop: () -> Unit,
) {
    val stopped = card.state == SubagentState.STOPPED
    Column(
        Modifier.fillMaxWidth().clip(Radius.lg).background(Cp.colors.bgModule).alpha(if (stopped) 0.55f else 1f)
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = Space.md, vertical = Space.sm),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    card.name,
                    style = MaterialTheme.typography.labelLarge,
                    color = Cp.colors.labelPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    stringResource(if (stopped) R.string.subagent_stopped else R.string.subagent_running),
                    style = MaterialTheme.typography.labelSmall,
                    color = Cp.colors.labelSecondary,
                )
            }
            if (!stopped) TextButton(onClick = onStop) { Text(stringResource(R.string.subagent_stop)) }
        }
        if (!stopped) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = Space.xs))
    }
}
