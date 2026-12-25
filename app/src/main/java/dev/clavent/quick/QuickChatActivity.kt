package dev.clavent.quick

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.clavent.ClaventApp
import dev.clavent.ui.theme.CpChip
import kotlinx.coroutines.flow.first
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.ui.ChatComposer
import dev.clavent.ui.ChatRow
import dev.clavent.ui.PendingApprovals
import dev.clavent.mcp.PauseGate
import dev.clavent.ui.chat.jobClock
import dev.clavent.ui.chat.jobDuration
import dev.clavent.ui.chat.workNow

/**
 * Small chat sheet over whatever app is open: from the bubble, the Quick Settings tile, "Claude'a sor" in the text
 * selection menu, or the share sheet. It stays open after sending and closes when Claude starts using the app underneath.
 */
class QuickChatActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ClaventApp
        val selected =
            intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
                ?: intent.getStringExtra(Intent.EXTRA_TEXT)
        // G0/S3: custom extras (prompt/context/voice) count only on intents we created
        // (nonce-marked); shared/selected text from other apps is honored as before.
        val internalEntry = EntryTokens.isInternal(this, intent)
        val honoredPrompt = EntryIntents.quickPrompt(internalEntry, intent.getStringExtra(EXTRA_PROMPT))
        // A prompt from another screen (Budget's receipt/voice buttons) goes in as typed; selected text gets quotes.
        val initial = honoredPrompt ?: selected?.let { "«$it»\n\n" } ?: ""
        if (opensFreshChat(honoredPrompt, app.chat.items.value.isNotEmpty(), savedInstanceState != null)) {
            app.chat.newChat()
        }
        val shared = sharedUris(intent)
        val context = EntryIntents.quickContext(internalEntry, intent.getStringExtra(EXTRA_CONTEXT))
        // The launcher shortcut "Sesli sor" cannot carry a boolean extra, so it uses its own action.
        val voice =
            EntryIntents.quickVoice(internalEntry, intent.getBooleanExtra(EXTRA_VOICE, false), intent.action, ACTION_VOICE)
        // Translucent windows ignore adjustResize; keep the sheet above the keyboard with Compose insets instead.
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)

        setContent {
            val theme by app.settings.theme.collectAsState()
            dev.clavent.ui.theme.ClaventTheme(theme) {
                val items by app.chat.items.collectAsState()
                val busy by app.chat.busy.collectAsState()
                val current by app.chat.current.collectAsState()
                val pending by app.approvals.pending.collectAsState()
                var expanded by rememberSaveable { mutableStateOf(false) }
                var sent by rememberSaveable { mutableStateOf(false) }
                // Open after sending so a second message can follow; gone once Clavent works on the screen, where its
                // touches would land on this panel.
                LaunchedEffect(sent) {
                    if (!sent) return@LaunchedEffect
                    dev.clavent.mcp.AgentStatus.screenActive.first { it }
                    if (!isFinishing) finish()
                }
                Box(
                    Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))
                        .clickable(remember { MutableInteractionSource() }, null) { finish() },
                    contentAlignment = Alignment.BottomCenter,
                ) {
                    Surface(
                        Modifier.fillMaxWidth().clickable(remember { MutableInteractionSource() }, null) {}
                            .imePadding().navigationBarsPadding(),
                        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                        tonalElevation = 6.dp,
                    ) {
                        Column(
                            Modifier.then(if (expanded) Modifier.fillMaxHeight(0.92f) else Modifier),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            val steps = remember(items) { turnTools(items) }
                            val head = remember(steps, pending.isEmpty()) { workNow(steps, emptyList(), pending.isNotEmpty()).head }
                            val clock = jobClock(busy)
                            QuickHead(
                                quickMood(busy, head),
                                when {
                                    busy && current.turnStartedAt > 0 -> jobDuration(current.turnStartedAt, clock)
                                    else -> context?.let { stringResource(R.string.chat_context, it) }
                                },
                                expanded,
                                QuickActions(
                                    onSize = { expanded = !expanded },
                                    onOpenApp = { openInApp() },
                                    onHideBubble = {
                                        app.bubble.hideByUser()
                                        if (!isFinishing) finish()
                                    },
                                    onClose = { finish() },
                                    onStop =
                                        if (busy) {
                                            { if (PauseGate.shared.paused.value) app.stopEverything() else app.chat.stop() }
                                        } else {
                                            null
                                        },
                                ),
                            )
                            // Only the conversation here: tool steps would push the reply out of this small sheet.
                            val stopped = stringResource(R.string.chat_stopped)
                            val visible = remember(items, expanded) { quickRows(items, stopped, if (expanded) MOST_LARGE else MOST_SMALL) }
                            val listState = androidx.compose.foundation.lazy.rememberLazyListState()
                            // To the very end, past a tall picture, and again when the keyboard or the "now" line changes the room.
                            LaunchedEffect(visible.size, busy) { if (visible.isNotEmpty()) listState.scrollToItem(visible.size - (if (busy) 0 else 1), Int.MAX_VALUE / 2) }
                            LazyColumn(
                                // fill=false: the list shrinks when the keyboard takes space, so the composer stays above it.
                                Modifier.fillMaxWidth().then(
                                    if (expanded) Modifier.weight(1f) else Modifier.weight(1f, fill = false).heightIn(max = 320.dp),
                                ).padding(horizontal = 12.dp),
                                state = listState,
                            ) {
                                items(visible, key = { it.key }) { ChatRow(it) }
                                // The reply being written says enough by itself.
                                if (busy && visible.lastOrNull() !is ChatItem.Assistant) {
                                    item(key = "now") { QuickNow(quickSentence(head, steps.isNotEmpty())) }
                                }
                            }
                            var pendingPreview by remember { mutableStateOf(app.bubble.pendingScreenPreview()) }
                            var pendingDo by remember { mutableStateOf(app.bubble.pendingScreenActionPreview()) }
                            val lookPrompt = stringResource(R.string.bubble_prompt_look)
                            pendingPreview?.let { preview ->
                                dev.clavent.bubble.ScreenSendPreviewCard(
                                    preview,
                                    onSend = {
                                        app.bubble.confirmPendingScreenLook()
                                        pendingPreview = null
                                        if (!isFinishing) finish()
                                    },
                                    onCancel = {
                                        app.bubble.cancelPendingScreenLook()
                                        pendingPreview = null
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                )
                            }
                            pendingDo?.let { preview ->
                                dev.clavent.bubble.ScreenActionPreviewCard(
                                    preview,
                                    onSend = {
                                        app.bubble.confirmPendingScreenAction()
                                        pendingDo = null
                                        if (!isFinishing) finish()
                                    },
                                    onCancel = {
                                        app.bubble.cancelPendingScreenAction()
                                        pendingDo = null
                                    },
                                    modifier = Modifier.padding(horizontal = 12.dp),
                                )
                            }
                            if (context != null && pendingPreview == null && pendingDo == null) {
                                dev.clavent.bubble.BubbleLookStrip(
                                    onAsk = { custom ->
                                        onLookOutcome(
                                            app.bubble.prepareScreenLook(context!!, lookPrompt, custom),
                                            context!!,
                                        ) { pendingPreview = it }
                                    },
                                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                                    onDo = { instruction ->
                                        onDoOutcome(
                                            app.bubble.prepareScreenAction(context!!, instruction),
                                            context!!,
                                        ) { pendingDo = it }
                                    },
                                )
                            }
                            // The bubble's old long-press menu lives here now (spec 2026-11-27-orion-bubble-design §3).
                            val quick = cardActions(context, busy)
                            if (quick.isNotEmpty()) {
                                Row(
                                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    quick.forEach { action ->
                                        CpChip(stringResource(cardActionLabel(action)), onClick = {
                                            val prompt = if (action == CardAction.SUMMARIZE) R.string.bubble_prompt_summarize else R.string.bubble_prompt_translate
                                            onLookOutcome(app.bubble.prepareScreenLook(context!!, getString(prompt)), context!!) { pendingPreview = it }
                                        })
                                    }
                                }
                            }
                            PendingApprovals(app.approvals)
                            // The live background bar; a tap opens the full app, where the preview and its buttons are.
                            dev.clavent.ui.chat.LiveRunBar(app, onPopOut = {
                                startActivity(android.content.Intent(this@QuickChatActivity, dev.clavent.MainActivity::class.java))
                                if (!isFinishing) finish()
                            })
                            ChatComposer(
                                app,
                                enabled = dev.clavent.chat.chatScreenState(current.isLegacy).showComposer,
                                busy = busy,
                                initialText = initial, context = context, initialAttachments = shared, startWithVoice = voice,
                                tools = { dev.clavent.ui.chat.MainComposerTools(app, it) },
                                onSent = {
                                    Toast.makeText(this@QuickChatActivity, R.string.chat_quick_sent, Toast.LENGTH_SHORT).show()
                                    sent = true
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun openInApp() {
        startActivity(
            Intent(this, dev.clavent.MainActivity::class.java)
                .putExtra(dev.clavent.MainActivity.EXTRA_TAB, dev.clavent.ui.nav.Destination.CHAT.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }

    /** A screen-look outcome in this card: preview stays, refusal/busy toast, sent closes the card. */
    private fun onLookOutcome(
        outcome: dev.clavent.bubble.ScreenLookOutcome,
        appLabel: String,
        onPreview: (dev.clavent.bubble.ScreenSendPreviewUi) -> Unit,
    ) {
        when (outcome) {
            is dev.clavent.bubble.ScreenLookOutcome.Preview -> onPreview(outcome.preview)
            is dev.clavent.bubble.ScreenLookOutcome.Refused -> {
                val res = dev.clavent.bubble.screenRefusalLabelRes(outcome.reason)
                val message =
                    if (outcome.reason == dev.clavent.policy.ScreenRefusal.APP_ACCESS_OFF) {
                        getString(res, appLabel)
                    } else {
                        getString(res)
                    }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
            dev.clavent.bubble.ScreenLookOutcome.Busy ->
                Toast.makeText(this, R.string.screen_look_busy, Toast.LENGTH_LONG).show()
            dev.clavent.bubble.ScreenLookOutcome.Sent -> if (!isFinishing) finish()
        }
    }

    /** A screen-do outcome in this card: plan preview stays, refusal/busy/blank toast, sent closes the card. */
    private fun onDoOutcome(
        outcome: dev.clavent.bubble.ScreenDoOutcome,
        appLabel: String,
        onPreview: (dev.clavent.bubble.ScreenActionPreviewUi) -> Unit,
    ) {
        when (outcome) {
            is dev.clavent.bubble.ScreenDoOutcome.Preview -> onPreview(outcome.preview)
            is dev.clavent.bubble.ScreenDoOutcome.Refused -> {
                val message =
                    when (outcome.reason) {
                        dev.clavent.bubble.ScreenDoRefusal.FINANCE_APP ->
                            getString(R.string.screen_do_finance_blocked, appLabel)
                        dev.clavent.bubble.ScreenDoRefusal.APP_ACCESS_OFF ->
                            getString(
                                dev.clavent.bubble.screenRefusalLabelRes(
                                    dev.clavent.policy.ScreenRefusal.APP_ACCESS_OFF,
                                ),
                                appLabel,
                            )
                        dev.clavent.bubble.ScreenDoRefusal.SECURE_WINDOW ->
                            getString(
                                dev.clavent.bubble.screenRefusalLabelRes(
                                    dev.clavent.policy.ScreenRefusal.SECURE_WINDOW,
                                ),
                            )
                        dev.clavent.bubble.ScreenDoRefusal.LOCKED ->
                            getString(R.string.screen_look_locked_blocked)
                    }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
            dev.clavent.bubble.ScreenDoOutcome.Busy ->
                Toast.makeText(this, R.string.screen_look_busy, Toast.LENGTH_LONG).show()
            dev.clavent.bubble.ScreenDoOutcome.BlankInstruction ->
                Toast.makeText(this, R.string.screen_do_empty_instruction, Toast.LENGTH_LONG).show()
        }
    }

    private fun cardActionLabel(action: CardAction): Int =
        when (action) {
            CardAction.SUMMARIZE -> R.string.card_act_summarize
            CardAction.TRANSLATE -> R.string.card_act_translate
        }

    private fun sharedUris(intent: Intent): List<Uri> =
        when (intent.action) {
            Intent.ACTION_SEND ->
                listOfNotNull(
                    if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(Intent.EXTRA_STREAM)
                    },
                )
            Intent.ACTION_SEND_MULTIPLE ->
                (
                    if (Build.VERSION.SDK_INT >= 33) {
                        intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                    }
                ).orEmpty()
            else -> emptyList()
        }

    companion object {
        private const val MOST_SMALL = 8
        private const val MOST_LARGE = 60
        const val EXTRA_CONTEXT = "context"
        const val EXTRA_VOICE = "voice"
        const val EXTRA_PROMPT = "prompt"

        // EXTRA_ENTRY_NONCE lives on EntryTokens in :overlay (G2/A1 seam, same wire value).
        const val ACTION_VOICE = "dev.clavent.action.VOICE"

        fun intent(
            context: Context,
            appContext: String?,
            voice: Boolean = false,
            /** Text placed in the composer as is. */
            prompt: String? = null,
            /** An image to attach (read permission is granted to this activity). */
            stream: Uri? = null,
        ) = Intent(context, QuickChatActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            .putExtra(EntryTokens.EXTRA_ENTRY_NONCE, EntryTokens.nonce(context))
            .putExtra(EXTRA_CONTEXT, appContext)
            .putExtra(EXTRA_VOICE, voice)
            .apply {
                prompt?.let { putExtra(EXTRA_PROMPT, it) }
                stream?.let {
                    action = Intent.ACTION_SEND
                    type = "image/*"
                    putExtra(Intent.EXTRA_STREAM, it)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            }
    }
}
