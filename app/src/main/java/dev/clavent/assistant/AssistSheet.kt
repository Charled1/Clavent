package dev.clavent.assistant

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.ui.ChatComposer
import dev.clavent.ui.PendingApprovals
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpIconButton
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Spec 2026-12-06, mockups 1-2 (B): small brand mark and what it heard, "Bu ekran: <app> · <title>" (✕ drops it),
 * three chips for this screen, approvals, a composer that starts listening, ⤢ to full screen. While thinking the
 * chips step aside and the belt lights; on the lock screen there is no screen to name.
 */
@Composable
fun AssistSheet(
    app: ClaventApp,
    locked: Boolean,
    onFull: () -> Unit,
    onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val items by app.chat.items.collectAsState()
    val busy by app.chat.busy.collectAsState()
    val current by app.chat.current.collectAsState()
    val seen by AssistContext.Holder.ctx.collectAsState()
    var dropped by remember { mutableStateOf(false) }
    var chip by remember { mutableStateOf<String?>(null) }
    val screen = seen.takeIf { !locked && !dropped }
    val lastUser = items.indexOfLast { it is ChatItem.User }
    val heard = (items.getOrNull(lastUser) as? ChatItem.User)?.let { dev.clavent.ui.typedText(it.text) }
    val reply = items.drop(lastUser + 1).filterIsInstance<ChatItem.Assistant>().lastOrNull()?.text?.takeIf { lastUser >= 0 }
    val tr = ctx.resources.configuration.locales[0].language == "tr"
    val ideas by produceState(emptyList<String>(), seen) {
        val pkg = AssistContext.Holder.pkg ?: return@produceState
        value =
            withContext(Dispatchers.IO) {
                runCatching { dev.clavent.ui.chat.loadAtlasIdeas(app, ctx, tr) }.getOrDefault(emptyList())
                    .filter { pkg in it.packages }.map { it.text }
            }
    }
    val summarize = stringResource(R.string.assist_summarize)
    Box(
        Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.35f))
            .clickable(remember { MutableInteractionSource() }, null) { onClose() },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().navigationBarsPadding().padding(Space.sm).clip(Radius.lg)
                .background(Cp.colors.bgLayer1).clickable(remember { MutableInteractionSource() }, null) {}.padding(Space.md),
            verticalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
                AssistantMark(busy)
                Column(Modifier.weight(1f)) {
                    Text(
                        heard?.let { "“$it”" } ?: stringResource(R.string.assist_listening),
                        style = MaterialTheme.typography.titleMedium,
                        color = Cp.colors.labelPrimary,
                        maxLines = 3,
                    )
                    if (busy) Text(stringResource(R.string.assist_thinking), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
                }
                CpIconButton(CpIcons.Expand, stringResource(R.string.assist_full), onFull)
            }
            reply?.let {
                Text(
                    it,
                    Modifier.fillMaxWidth().heightIn(max = 180.dp).verticalScroll(rememberScrollState()),
                    style = MaterialTheme.typography.bodyMedium,
                    color = Cp.colors.labelSecondary,
                )
            }
            screen?.let { s ->
                val line = s.title?.let { t -> stringResource(R.string.assist_context, s.app, t) } ?: stringResource(R.string.assist_context_app, s.app)
                val close = stringResource(R.string.assist_context_close)
                Row(
                    Modifier.clip(Radius.md).background(Cp.colors.bgLayer2).clickable(role = Role.Button) { dropped = true }
                        .semantics { contentDescription = close }.padding(horizontal = Space.md, vertical = Space.xs),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Space.xs),
                ) {
                    Text(line, style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelSecondary)
                    androidx.compose.material3.Icon(CpIcons.Close, null, Modifier.size(12.dp), tint = Cp.colors.labelTertiary)
                }
            }
            if (!busy && heard == null) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
                    AssistChips.pick(if (screen != null) ideas else emptyList(), summarize).forEach { c ->
                        CpChip(c, onClick = { chip = c })
                    }
                }
            }
            OwnerConfirm(app)
            PendingApprovals(app.approvals)
            ChatComposer(
                app,
                enabled = dev.clavent.chat.chatScreenState(current.isLegacy).showComposer,
                busy = busy,
                context = screen?.app,
                inject = chip,
                onInjected = { chip = null },
                startWithVoice = true,
            )
        }
    }
}

@Composable
private fun AssistantMark(busy: Boolean) {
    Box(
        Modifier.size(46.dp).clip(CircleShape).background(Cp.colors.bgLayer2),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(
            androidx.compose.ui.res.painterResource(R.drawable.ic_clavent),
            contentDescription = null,
            modifier = Modifier.size(36.dp),
        )
        if (busy) {
            androidx.compose.material3.CircularProgressIndicator(
                modifier = Modifier.size(44.dp),
                color = Cp.colors.accentText,
                strokeWidth = 2.dp,
            )
        }
    }
}

/** ADR-0053: a call from a lock-screen session waits here; the system keyguard asks for the owner's fingerprint. */
@Composable
private fun OwnerConfirm(app: dev.clavent.ClaventApp) {
    val asking by app.ownerGate.asking.collectAsState()
    if (!asking) return
    val activity = LocalContext.current as? android.app.Activity ?: return
    Column(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.assist_owner_why), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        dev.clavent.ui.theme.CpButton(
            text = stringResource(R.string.assist_owner_confirm),
            onClick = {
                val km = activity.getSystemService(android.app.KeyguardManager::class.java)
                if (km == null) {
                    app.ownerGate.declined()
                } else {
                    km.requestDismissKeyguard(
                        activity,
                        object : android.app.KeyguardManager.KeyguardDismissCallback() {
                            override fun onDismissSucceeded() = app.ownerGate.ownerPresent()

                            override fun onDismissCancelled() = app.ownerGate.declined()

                            override fun onDismissError() = app.ownerGate.declined()
                        },
                    )
                }
            },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}
