package dev.clavent.quick

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.bubble.BubbleLookStrip
import dev.clavent.bubble.ScreenActionPreviewCard
import dev.clavent.bubble.ScreenActionPreviewUi
import dev.clavent.bubble.ScreenDoOutcome
import dev.clavent.bubble.ScreenDoRefusal
import dev.clavent.bubble.ScreenLookOutcome
import dev.clavent.bubble.ScreenSendPreviewCard
import dev.clavent.bubble.ScreenSendPreviewUi
import dev.clavent.bubble.screenRefusalLabelRes
import dev.clavent.chat.chatScreenState
import dev.clavent.mcp.AgentStatus
import dev.clavent.policy.ScreenRefusal
import dev.clavent.ui.ChatComposer
import dev.clavent.ui.PendingApprovals
import dev.clavent.ui.chat.LiveRunBar
import dev.clavent.ui.chat.MainComposerTools
import dev.clavent.ui.chat.jobClock
import dev.clavent.ui.chat.jobDuration
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.ClaventTheme
import kotlinx.coroutines.flow.first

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
        WindowCompat.setDecorFitsSystemWindows(window, false)

        setContent {
            val theme by app.settings.theme.collectAsState()
            ClaventTheme(theme) {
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
                    AgentStatus.screenActive.first { it }
                    if (!isFinishing) finish()
                }
                val work = rememberSmallWork(items, pending.isNotEmpty())
                val clock = jobClock(busy)
                SmallChat(expanded, onClose = { finish() }) {
                    QuickHead(
                        quickMood(busy, work.head),
                        when {
                            busy && current.turnStartedAt > 0 -> jobDuration(current.turnStartedAt, clock)
                            else -> context?.let { stringResource(R.string.chat_context, it) }
                        },
                        expanded,
                        QuickActions(
                            onSize = { expanded = !expanded },
                            onClose = { finish() },
                            onStop = if (busy) ({ app.stopTurn() }) else null,
                            more =
                                listOf(
                                    R.string.quick_open_app to { openInApp() },
                                    R.string.quick_hide_bubble to {
                                        app.bubble.hideByUser()
                                        if (!isFinishing) finish()
                                    },
                                ),
                        ),
                    )
                    SmallTalk(items, busy, expanded, work)
                    var pendingPreview by remember { mutableStateOf(app.bubble.pendingScreenPreview()) }
                    var pendingDo by remember { mutableStateOf(app.bubble.pendingScreenActionPreview()) }
                    val lookPrompt = stringResource(R.string.bubble_prompt_look)
                    pendingPreview?.let { preview ->
                        ScreenSendPreviewCard(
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
                        ScreenActionPreviewCard(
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
                    if (context != null && !busy && pendingPreview == null && pendingDo == null) {
                        fun look(prompt: String) = onLookOutcome(app.bubble.prepareScreenLook(context, prompt), context) { pendingPreview = it }
                        BubbleLookStrip(
                            onAsk = { look(lookPrompt) },
                            onDo = { onDoOutcome(app.bubble.prepareScreenAction(context, it), context) { plan -> pendingDo = plan } },
                            more =
                                listOf(
                                    R.string.card_act_summarize to { look(getString(R.string.bubble_prompt_summarize)) },
                                    R.string.card_act_translate to { look(getString(R.string.bubble_prompt_translate)) },
                                ),
                        )
                    }
                    PendingApprovals(app.approvals)
                    // The live background bar; a tap opens the full app, where the preview and its buttons are.
                    LiveRunBar(app, onPopOut = {
                        startActivity(Intent(this@QuickChatActivity, MainActivity::class.java))
                        if (!isFinishing) finish()
                    })
                    ChatComposer(
                        app,
                        enabled = chatScreenState(current.isLegacy).showComposer,
                        busy = busy,
                        initialText = initial, context = context, initialAttachments = shared, startWithVoice = voice,
                        tools = { MainComposerTools(app) },
                        onSent = {
                            Toast.makeText(this@QuickChatActivity, R.string.chat_quick_sent, Toast.LENGTH_SHORT).show()
                            sent = true
                        },
                    )
                }
            }
        }
    }

    private fun openInApp() {
        startActivity(
            Intent(this, MainActivity::class.java)
                .putExtra(MainActivity.EXTRA_TAB, Destination.CHAT.name)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        finish()
    }

    /** A screen-look outcome in this card: preview stays, refusal/busy toast, sent closes the card. */
    private fun onLookOutcome(
        outcome: ScreenLookOutcome,
        appLabel: String,
        onPreview: (ScreenSendPreviewUi) -> Unit,
    ) {
        when (outcome) {
            is ScreenLookOutcome.Preview -> onPreview(outcome.preview)
            is ScreenLookOutcome.Refused -> {
                val res = screenRefusalLabelRes(outcome.reason)
                val message =
                    if (outcome.reason == ScreenRefusal.APP_ACCESS_OFF) {
                        getString(res, appLabel)
                    } else {
                        getString(res)
                    }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
            ScreenLookOutcome.Busy ->
                Toast.makeText(this, R.string.screen_look_busy, Toast.LENGTH_LONG).show()
            ScreenLookOutcome.Sent -> if (!isFinishing) finish()
        }
    }

    /** A screen-do outcome in this card: plan preview stays, refusal/busy/blank toast, sent closes the card. */
    private fun onDoOutcome(
        outcome: ScreenDoOutcome,
        appLabel: String,
        onPreview: (ScreenActionPreviewUi) -> Unit,
    ) {
        when (outcome) {
            is ScreenDoOutcome.Preview -> onPreview(outcome.preview)
            is ScreenDoOutcome.Refused -> {
                val message =
                    when (outcome.reason) {
                        ScreenDoRefusal.FINANCE_APP ->
                            getString(R.string.screen_do_finance_blocked, appLabel)
                        ScreenDoRefusal.APP_ACCESS_OFF ->
                            getString(
                                screenRefusalLabelRes(
                                    ScreenRefusal.APP_ACCESS_OFF,
                                ),
                                appLabel,
                            )
                        ScreenDoRefusal.SECURE_WINDOW ->
                            getString(
                                screenRefusalLabelRes(
                                    ScreenRefusal.SECURE_WINDOW,
                                ),
                            )
                        ScreenDoRefusal.LOCKED ->
                            getString(R.string.screen_look_locked_blocked)
                    }
                Toast.makeText(this, message, Toast.LENGTH_LONG).show()
            }
            ScreenDoOutcome.Busy ->
                Toast.makeText(this, R.string.screen_look_busy, Toast.LENGTH_LONG).show()
            ScreenDoOutcome.BlankInstruction ->
                Toast.makeText(this, R.string.screen_do_empty_instruction, Toast.LENGTH_LONG).show()
        }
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
