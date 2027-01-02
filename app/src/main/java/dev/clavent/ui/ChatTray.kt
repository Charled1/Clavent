package dev.clavent.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.mcp.PauseGate
import dev.clavent.ui.chat.ChatLayout
import dev.clavent.ui.chat.JobsStrip
import dev.clavent.ui.chat.LiveRunBar
import dev.clavent.ui.chat.PendingQuestions
import dev.clavent.ui.chat.PlanOffer
import dev.clavent.ui.chat.PlanStrip
import dev.clavent.ui.chat.SubagentCardsBar
import dev.clavent.ui.chat.WorkTray
import dev.clavent.ui.chat.imeVisible
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.settings.SettingsPage
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space

/** Every card above the composer shares one capped, scrolling tray, so the conversation keeps room. */
@Composable
internal fun ChatTray(
    app: ClaventApp,
    asking: Boolean,
    editing: Boolean,
    /** Puts the last request back into the field; null when there is none to change. */
    onChange: (() -> Unit)?,
    onStopEditing: () -> Unit,
    /** Shows the live screen as a window; null while it already is one. */
    onPopOut: (() -> Unit)?,
    onNavigate: (Destination) -> Unit,
    onOpenSettings: (SettingsPage) -> Unit,
    draft: String = "",
) {
    val trayMax =
        ChatLayout.trayMaxDp(
            LocalConfiguration.current.screenHeightDp,
            imeVisible(),
            asking = asking,
        )
    Column(
        Modifier.fillMaxWidth().heightIn(max = trayMax.dp)
            .verticalScroll(rememberScrollState()),
    ) {
        CompositionLocalProvider(LocalApprovalEdit provides onChange) {
            PendingApprovals(app.approvals) {
                onOpenSettings(SettingsPage.APP_ACCESS)
            }
        }
        PendingQuestions(app.questions)
        PlanStrip(app.chat)
        PlanOffer(app.chat, draft)
        WorkTray(app, onOpenAutomation = { onNavigate(Destination.AUTOMATION) })
        JobsStrip(app)
        val paused by PauseGate.shared.paused.collectAsState()
        if (paused) {
            Text(
                stringResource(R.string.chat_paused_strip),
                Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.xs),
                style = MaterialTheme.typography.labelMedium,
                color = Cp.colors.accentText,
            )
        }
        if (editing) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = Space.md),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    stringResource(R.string.chat_editing),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.labelMedium,
                    color = Cp.colors.labelSecondary,
                )
                TextButton(onClick = onStopEditing) {
                    Text(stringResource(R.string.chat_editing_cancel))
                }
            }
        }
        onPopOut?.let { LiveRunBar(app, onPopOut = it) }
        SubagentCardsBar(app)
    }
}
