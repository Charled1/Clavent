package dev.clavent.assistant

import android.app.Activity
import android.app.KeyguardManager
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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
import dev.clavent.chat.chatScreenState
import dev.clavent.quick.BubbleMood
import dev.clavent.quick.QuickActions
import dev.clavent.quick.QuickHead
import dev.clavent.quick.SmallChat
import dev.clavent.quick.SmallTalk
import dev.clavent.quick.lockedRows
import dev.clavent.quick.quickMood
import dev.clavent.quick.rememberSmallWork
import dev.clavent.ui.ChatComposer
import dev.clavent.ui.PendingApprovals
import dev.clavent.ui.chat.MainComposerTools
import dev.clavent.ui.chat.jobClock
import dev.clavent.ui.chat.jobDuration
import dev.clavent.ui.chat.loadAtlasIdeas
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpButton
import dev.clavent.ui.theme.CpChip
import dev.clavent.ui.theme.CpIcons
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.voice.VoiceState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * The small chat as the power button and the wake word open it: already listening. It adds two things: "Bu ekran: <app>"
 * (a tap drops it) with ideas for that screen, and on a locked phone the owner's fingerprint. The locked sheet shows no
 * earlier talk, no screen and no settings.
 */
@Composable
fun AssistSheet(
    app: ClaventApp,
    locked: Boolean,
    onFull: () -> Unit,
    onClose: () -> Unit,
) {
    val items by app.chat.items.collectAsState()
    val busy by app.chat.busy.collectAsState()
    val current by app.chat.current.collectAsState()
    val pending by app.approvals.pending.collectAsState()
    val voice by app.voice.state.collectAsState()
    val seen by AssistContext.Holder.ctx.collectAsState()
    var dropped by remember { mutableStateOf(false) }
    var chip by remember { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf(false) }
    val screen = seen.takeIf { !locked && !dropped }
    val listening = voice == VoiceState.LISTENING
    val shown = if (locked) lockedRows(items) else items
    val work = rememberSmallWork(items, pending.isNotEmpty())
    val clock = jobClock(busy)
    SmallChat(expanded, onClose) {
        QuickHead(
            if (listening) BubbleMood.LISTENING else quickMood(busy, work.head),
            when {
                listening -> stringResource(R.string.assist_listening)
                busy && current.turnStartedAt > 0 -> jobDuration(current.turnStartedAt, clock)
                else -> null
            },
            expanded,
            QuickActions(
                onSize = { expanded = !expanded },
                onClose = onClose,
                onStop = if (busy) ({ app.stopTurn() }) else null,
                more = listOf(R.string.assist_full to onFull),
            ),
        )
        SmallTalk(shown, busy, expanded, work)
        screen?.let { ScreenLine(it) { dropped = true } }
        if (!busy && shown.none { it is ChatItem.User }) Ideas(app, screen != null) { chip = it }
        OwnerConfirm(app)
        PendingApprovals(app.approvals)
        ChatComposer(
            app,
            enabled = chatScreenState(current.isLegacy).showComposer,
            busy = busy,
            context = screen?.app,
            inject = chip,
            onInjected = { chip = null },
            startWithVoice = true,
            // How much Clavent may do and with which model is not changed from a locked phone.
            tools = if (locked) null else ({ MainComposerTools(app) }),
        )
    }
}

@Composable
internal fun ScreenLine(
    screen: AssistContext.Ctx,
    onDrop: () -> Unit,
) {
    val line = screen.title?.let { stringResource(R.string.assist_context, screen.app, it) } ?: stringResource(R.string.assist_context_app, screen.app)
    val close = stringResource(R.string.assist_context_close)
    Row(
        Modifier.padding(horizontal = Space.sm).heightIn(min = Space.touch).clip(Radius.md).clickable(role = Role.Button, onClick = onDrop)
            .semantics { contentDescription = "$line, $close" }.padding(horizontal = Space.sm),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(Space.sm),
    ) {
        Text(line, Modifier.weight(1f, fill = false), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary, maxLines = 1)
        Icon(CpIcons.Close, null, Modifier.size(14.dp), tint = Cp.colors.labelTertiary)
    }
}

@Composable
private fun Ideas(
    app: ClaventApp,
    forScreen: Boolean,
    onPick: (String) -> Unit,
) {
    val ctx = LocalContext.current
    val tr = ctx.resources.configuration.locales[0].language == "tr"
    val ideas by produceState(emptyList<String>(), forScreen) {
        val pkg = AssistContext.Holder.pkg ?: return@produceState
        value =
            withContext(Dispatchers.IO) {
                runCatching { loadAtlasIdeas(app, ctx, tr) }.getOrDefault(emptyList())
                    .filter { pkg in it.packages }.map { it.text }
            }
    }
    val summarize = stringResource(R.string.assist_summarize)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Space.md), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        AssistChips.pick(if (forScreen) ideas else emptyList(), summarize).forEach { c -> CpChip(c, onClick = { onPick(c) }) }
    }
}

/** ADR-0053: a call from a lock-screen session waits here; the system keyguard asks for the owner's fingerprint. */
@Composable
private fun OwnerConfirm(app: ClaventApp) {
    val asking by app.ownerGate.asking.collectAsState()
    if (!asking) return
    val activity = LocalContext.current as? Activity ?: return
    Column(Modifier.fillMaxWidth().padding(horizontal = Space.md, vertical = Space.sm), verticalArrangement = Arrangement.spacedBy(Space.sm)) {
        Text(stringResource(R.string.assist_owner_why), style = MaterialTheme.typography.bodyMedium, color = Cp.colors.labelSecondary)
        CpButton(
            text = stringResource(R.string.assist_owner_confirm),
            onClick = {
                val km = activity.getSystemService(KeyguardManager::class.java)
                if (km == null) {
                    app.ownerGate.declined()
                } else {
                    km.requestDismissKeyguard(
                        activity,
                        object : KeyguardManager.KeyguardDismissCallback() {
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
