package dev.clavent.live

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.SystemClock
import android.provider.Settings
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.assistant.Outcome
import dev.clavent.assistant.Spoken
import dev.clavent.assistant.VoiceApproval
import dev.clavent.chat.ChatItem
import dev.clavent.diag.DiagLog
import dev.clavent.engine.ThinkLevels
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.MoneyActions
import dev.clavent.tools.apps.InstalledApps
import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.ApprovalLook
import dev.clavent.voice.VoiceController
import dev.clavent.voice.VoiceError
import dev.clavent.voice.VoiceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** The app's [VoiceController] as the live talk's ear and mouth. */
internal class ControllerSpeech(
    private val voice: VoiceController,
    private val mayInterrupt: () -> Boolean,
) : PhoneSpeech {
    var onBargeIn: () -> Unit = {}
    var onCut: () -> Unit = {}

    override val speechDetected get() = voice.speechDetected

    override val alternatives get() = voice.alternatives

    val listening get() = voice.state.value == VoiceState.LISTENING

    override fun listen(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (VoiceError) -> Unit,
    ) = voice.startListening(onPartial, onFinal, onError)

    override fun stopListening() = voice.cancelListening()

    override fun speak(
        text: String,
        exact: Boolean,
        onDone: () -> Unit,
    ) {
        // Set every time: a closing voice screen of the app clears both.
        voice.onBargeIn = if (mayInterrupt()) onBargeIn else null
        voice.onSpeechCut = onCut
        if (exact) voice.speakLocal(text, onDone = onDone) else voice.speak(text, hold = true, onDone = onDone)
    }

    override fun endSpeech() = voice.endSpeech()

    override fun stopSpeaking() = voice.stopSpeaking()

    fun close() {
        voice.onBargeIn = null
        voice.onSpeechCut = null
    }
}

/**
 * Paying, ordering and deleting come as ordinary touches on somebody else's button: a spoken yes is not enough for them.
 * A message or a call the user has just heard read out may go by voice, as in voice mode.
 */
internal val ApprovalCenter.Pending.needsHand
    get() = mustAsk || MoneyActions.isMoney(tool) || (ApprovalLook.kind(tool) != ApprovalKind.MESSAGE && (outward || FINAL.containsMatchIn("$title $detail")))

/** Words on buttons that spend or erase. */
private val FINAL =
    Regex(
        "(?<![\\p{L}])(sat[ıi]n al|sipari[şs]|öde|ödeme\\p{L}*|sil|siliyor|kald[ıi]r|buy|order|pay|purchase|delete|remove)(?![\\p{L}])",
        RegexOption.IGNORE_CASE,
    )

/** Answers approval cards by voice, by the same rules as voice mode: whole words, never money or the lock. */
internal class LiveCards(
    private val approvals: ApprovalCenter,
    private val voice: PhoneVoice,
    private val byVoice: () -> Boolean,
    private val locked: () -> Boolean,
    private val text: (Int) -> String,
) {
    private var asked: Int? = null
    private var again = false

    fun show(card: ApprovalCenter.Pending?) {
        if (card?.id == asked) return
        asked = card?.id
        again = false
        voice.cardAnswer = null
        if (card == null) return
        val money = ApprovalLook.needsBiometric(ApprovalLook.kind(card.tool))
        val how =
            when {
                money -> text(R.string.voice_approval_money)
                card.needsHand -> text(R.string.live_say_tap)
                byVoice() -> text(R.string.voice_approval_ask)
                else -> ""
            }
        if (byVoice()) voice.cardAnswer = { answer(card, it) }
        voice.readAside("${VoiceApproval.question(card.title, card.detail)} $how".trim())
    }

    /** True when the words were for the card. "Dur" and the like still go to the talk. */
    private fun answer(
        card: ApprovalCenter.Pending,
        heard: String,
    ): Boolean {
        if (approvals.pending.value.none { it.id == card.id }) return false
        val spoken = VoiceApproval.parse(heard)
        if (spoken == Spoken.UNCLEAR && LiveWords.of(heard, taken = false) != null) return false
        when (VoiceApproval.reply(ApprovalLook.kind(card.tool), locked(), spoken)) {
            // Paying and deleting come as ordinary touches; only a hand on the button says yes to them.
            Outcome.ALLOW ->
                if (card.needsHand) {
                    voice.readAside(text(R.string.live_say_tap))
                } else {
                    approvals.resolve(card.id, allow = true)
                    voice.readAside(text(R.string.voice_approval_yes))
                }
            Outcome.DENY -> {
                approvals.resolve(card.id, allow = false)
                voice.readAside(text(R.string.voice_approval_no))
            }
            Outcome.NEEDS_FINGER -> voice.readAside(text(R.string.voice_approval_money))
            Outcome.NEEDS_UNLOCK -> voice.readAside(text(R.string.voice_approval_locked))
            Outcome.ASK_AGAIN ->
                if (!again) {
                    again = true
                    voice.readAside(text(R.string.voice_approval_unclear))
                }
        }
        return true
    }
}

/** One live talk on the phone's own voice: puts the session, its voice and its hands together. */
class LiveTalk(
    private val app: ClaventApp,
    private val scope: CoroutineScope,
) {
    private val speech = ControllerSpeech(app.voice) { app.settings.bargeIn.value }
    private val voice =
        PhoneVoice(scope, speech, PhoneLines(app.getString(R.string.live_say_taken), app.getString(R.string.live_say_failed)))
    private val cards =
        LiveCards(
            app.approvals,
            voice,
            { app.settings.voiceApproval.value },
            { app.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true },
            app::getString,
        )
    private val hands =
        ClaventHands(
            ::openChat,
            app.approvals.pending,
            { app.settings.narration.value },
            ::show,
            patience = app.getString(R.string.live_say_patience),
            log = { DiagLog.log("live", it) },
        )
    val session =
        LiveSession(
            scope,
            LiveParts(voice, hands, voice),
            LiveSetup(
                instructions = "",
                tools = listOf(LiveTool(PhoneVoice.ASK, "", JsonObject(emptyMap()))),
                limits = LiveLimits(maxMs = app.settings.liveMinutes.value * MINUTE_MS),
            ),
            SystemClock::elapsedRealtime,
        ) { DiagLog.log("live", it) }
    val view: StateFlow<LiveView> get() = session.view

    init {
        voice.join = hands::join
        voice.onQuiet = session::playerQuiet
        speech.onBargeIn = session::bargeIn
        speech.onCut = voice::silenced
    }

    fun start() {
        app.agentScreen.keepInFront = !app.settings.liveBehind.value
        app.chat.quickRoute = { it.copy(effort = ThinkLevels.UNKNOWN.brief(it.effort)) }
        app.chat.quick = app.settings.liveQuick.value
        scope.launch(Dispatchers.IO) {
            val names = runCatching { InstalledApps(app).launchable().map { it.label } }.getOrDefault(emptyList())
            app.voice.likelyWords = { listOf("Clavent") + names.take(MAX_NAMES) }
        }
        LiveDesk.open(session)
        scope.launch {
            app.approvals.pending.map { it.firstOrNull() }.collect { if (view.value.phase == LivePhase.LIVE) cards.show(it) }
        }
    }

    fun mute(on: Boolean) {
        voice.mute(on)
        session.mute(on)
    }

    /** Another part of the app may have taken the microphone; then nobody would listen any more. */
    fun check() = voice.check(speech.listening)

    /** The app Clavent works in comes to the user's screen, and the work goes on there. */
    fun show() {
        app.agentScreen.keepInFront = true
        scope.launch { app.agentScreen.bringToFront() }
    }

    fun close() {
        app.agentScreen.keepInFront = false
        app.chat.quick = false
        app.voice.likelyWords = { emptyList() }
        speech.close()
    }

    private fun openChat(): LiveChat {
        app.chat.leaveHome()
        val run = app.chat.current.value
        return object : LiveChat {
            override val items: StateFlow<List<ChatItem>> = run.items
            override val busy = run.busy

            override fun session() = run.sessionId

            override fun send(text: String) {
                // The user may have opened another chat since; the request belongs to the one it was asked in.
                if (app.chat.current.value !== run) app.chat.focus(run)
                app.chat.send(text)
            }

            override fun stop() = run.stop()
        }
    }

    companion object {
        private const val MAX_NAMES = 120
        private const val MINUTE_MS = 60_000L

        fun canStart(context: Context): Boolean =
            Settings.canDrawOverlays(context) &&
                context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
    }
}
