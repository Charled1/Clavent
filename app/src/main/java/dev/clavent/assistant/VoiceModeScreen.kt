package dev.clavent.assistant

import android.Manifest
import android.app.KeyguardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.SystemClock
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.live.LiveService
import dev.clavent.policy.ApprovalCenter
import dev.clavent.quick.BubbleMood
import dev.clavent.quick.lockedRows
import dev.clavent.quick.quickMood
import dev.clavent.quick.rememberSmallWork
import dev.clavent.ui.ApprovalLook
import dev.clavent.ui.PendingApprovals
import dev.clavent.ui.chat.jobClock
import dev.clavent.ui.chat.jobDuration
import dev.clavent.ui.chat.liveFrame
import dev.clavent.ui.nav.Destination
import dev.clavent.ui.theme.page
import dev.clavent.voice.VoiceError
import dev.clavent.voice.VoiceFlow
import dev.clavent.voice.VoiceState
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The spoken chat: hears, sends, reads the reply sentence by sentence and opens the microphone again (hands-free). What it
 * looks like is [SpokenChat], the same chat as the written one.
 */
@Composable
fun VoiceModeScreen(
    app: ClaventApp,
    onClose: () -> Unit,
    autoListen: Boolean = true,
) {
    val context = LocalContext.current
    val voice = app.voice
    val vstate by voice.state.collectAsState()
    val items by app.chat.items.collectAsState()
    val busy by app.chat.busy.collectAsState()
    val current by app.chat.current.collectAsState()
    val narration by app.settings.narration.collectAsState()
    val showScreen by app.settings.voiceShowScreen.collectAsState()
    val pending by app.approvals.pending.collectAsState()
    val voiceApproval by app.settings.voiceApproval.collectAsState()
    val bargeIn by app.settings.bargeIn.collectAsState()
    val occupied by app.agentScreen.occupied.collectAsState()

    var cardHandled by remember { mutableStateOf<Int?>(null) }
    var cardListening by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    var inputError by remember { mutableStateOf<VoiceError?>(null) }
    var heard by remember { mutableStateOf("") }
    var sinceKey by remember { mutableStateOf<String?>(null) }
    var waitingSince by remember { mutableStateOf<Int?>(null) }
    var muted by remember { mutableStateOf(false) }
    var hushed by remember { mutableStateOf(false) }
    var closed by remember { mutableStateOf(false) }
    val spoken = remember { SpokenTurn() }
    val queue = remember { SpeechQueue() }
    // Every chain of spoken lines has a number; a line that ends late must not continue a chain that was replaced.
    var chain by remember { mutableStateOf(0) }
    // The user's voice cut Clavent off and nothing has been understood yet (a cough, a door): the reply may go on.
    var maybeFalseCut by remember { mutableStateOf(false) }
    var listenSince by remember { mutableLongStateOf(0L) }
    // "Tamam Clavent" after a request: answer it, then close.
    var lastTurn by remember { mutableStateOf(false) }
    var listenAfter by remember { mutableStateOf(false) }
    var talking by remember { mutableStateOf(false) }

    val audioPermission =
        rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission(),
        ) { granted ->
            if (granted) started = true else inputError = VoiceError.PERMISSION
        }

    fun listen(fresh: Boolean = true) {
        if (closed) return
        if (!started) {
            if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                started = true
            } else {
                audioPermission.launch(Manifest.permission.RECORD_AUDIO)
            }
            return
        }
        heard = ""
        inputError = null
        if (fresh) listenSince = SystemClock.elapsedRealtime()

        // Nothing was said: a false interruption goes on with the reply, otherwise the talk stays open for 10 s.
        fun nothingHeard() {
            heard = ""
            when {
                maybeFalseCut -> maybeFalseCut = false
                closed || app.approvals.pending.value.isNotEmpty() -> Unit
                !VoiceFlow.silenceEnds(SystemClock.elapsedRealtime() - listenSince) -> listen(fresh = false)
            }
        }
        voice.startListening(
            onPartial = { heard = it },
            onFinal = { text ->
                val take = VoiceFlow.heard(text)
                when {
                    text.isBlank() -> nothingHeard()
                    take.ended && take.text.isBlank() -> onClose()
                    else -> {
                        heard = take.text
                        hushed = muted
                        chain++
                        talking = false
                        spoken.reset()
                        queue.clear()
                        listenAfter = false
                        maybeFalseCut = false
                        sinceKey = null
                        if (VoiceNarration.isStop(take.text)) {
                            app.chat.stop()
                            listen()
                        } else {
                            lastTurn = take.ended
                            waitingSince = items.size
                            app.chat.send(VoiceNarration.prefix(take.text))
                        }
                    }
                }
            },
            onError = { e ->
                if (e == VoiceError.SILENCE) {
                    nothingHeard()
                } else {
                    heard = ""
                    inputError = e
                    maybeFalseCut = false
                }
            },
        )
    }

    // One queue, one chain: lines are spoken in order; after the reply the microphone opens again (hands-free).
    fun speakNext() {
        if (hushed || closed) {
            talking = false
            if (!queue.interrupted) {
                queue.clear()
                listenAfter = false
            }
            return
        }
        val next = queue.next()
        if (next == null) {
            talking = false
            // Between two sentences of a reply still being written the speech session stays; here it is over.
            if (sinceKey == null) voice.endSpeech()
            if (listenAfter) {
                listenAfter = false
                if (lastTurn) onClose() else listen()
            }
            return
        }
        talking = true
        val mine = ++chain
        voice.speak(next, hold = true) { if (mine == chain) speakNext() }
    }

    // The message just sent: its user item marks where this turn's lines start.
    LaunchedEffect(items, waitingSince) {
        val from = waitingSince ?: return@LaunchedEffect
        items.drop(from).firstOrNull { it is ChatItem.User }?.let {
            sinceKey = it.key
            waitingSince = null
        }
    }
    // Sentences as the model writes them; the narration level decides about status lines (SpokenTurn).
    LaunchedEffect(items, busy, sinceKey, maybeFalseCut) {
        if (maybeFalseCut) return@LaunchedEffect
        if (queue.interrupted) {
            // Nobody spoke after all: go on with the sentence that was cut.
            queue.resume()
            hushed = muted
            if (voice.state.value == VoiceState.LISTENING) voice.cancelListening()
        }
        val key = sinceKey
        if (key != null) {
            val reply = if (!busy && waitingSince == null) VoiceNarration.reply(items, key) else null
            val failure = if (!busy && waitingSince == null) VoiceNarration.failure(items, key) else null
            val over = reply != null || failure != null
            val lines = spoken.next(items, key, narration, finished = over) + listOfNotNull(failure)
            if (!hushed) queue.add(lines)
            if (over) {
                sinceKey = null
                listenAfter = !hushed
            }
        }
        if (!talking && !cardListening && (!queue.isEmpty || listenAfter)) speakNext()
        // A tool runs now: the reply is not being written, so the microphone and the audio go back.
        if (!talking && items.lastOrNull() !is ChatItem.Assistant) voice.endSpeech()
    }
    LaunchedEffect(Unit) { if (autoListen) listen() }
    LaunchedEffect(started) {
        if (started && pending.isEmpty()) listen()
    }

    // ADR-0054: talking over Clavent hushes it like a tap and opens the microphone
    // (an approval card's own listening wins).
    fun bargeInNow(byVoice: Boolean) {
        if (closed || pending.isNotEmpty()) return
        hushed = true
        if (byVoice) {
            queue.interrupt()
        } else {
            queue.clear()
            listenAfter = false
        }
        maybeFalseCut = byVoice
        voice.stopSpeaking()
        if (voice.state.value != VoiceState.LISTENING) listen()
    }
    DisposableEffect(bargeIn, started) {
        voice.onBargeIn = if (bargeIn && started) ({ bargeInNow(byVoice = true) }) else null
        voice.onSpeechCut = {
            hushed = true
            queue.clear()
            listenAfter = false
            maybeFalseCut = false
        }
        onDispose {
            voice.onBargeIn = null
            voice.onSpeechCut = null
        }
    }
    // Some recognisers send only a final transcript. Respect speech onset even without partial words.
    LaunchedEffect(maybeFalseCut) {
        if (!maybeFalseCut) return@LaunchedEffect
        delay(FALSE_CUT_MS)
        if (!voice.speechDetected) maybeFalseCut = false
    }

    // Device check 3.12: while a job runs and Clavent is quiet the mic stays open for a stop word
    // ("dur", "iptal"); other words are shown but not sent. A recogniser that keeps failing fast
    // (not silence) turns this off for the screen's life.
    var stopMicOff by remember { mutableStateOf(false) }
    var stopListening by remember { mutableStateOf(false) }
    var stopFailures by remember { mutableStateOf(0) }

    fun listenForStop() {
        if (closed || stopMicOff) return
        stopListening = true
        voice.startListening(
            onPartial = { heard = it },
            onFinal = { text ->
                stopListening = false
                heard = text
                if (VoiceNarration.isStop(text)) {
                    sinceKey = null
                    app.chat.stop()
                    listen()
                }
            },
            onError = { e ->
                stopListening = false
                stopFailures = if (e == VoiceError.SILENCE) 0 else stopFailures + 1
                if (stopFailures >= STOP_MIC_MAX_FAILURES) stopMicOff = true
            },
        )
    }
    LaunchedEffect(started, busy, talking, vstate, cardListening, pending.isEmpty()) {
        // A spoken line cancels the take without a callback: without this the stop word was never heard again.
        if (voice.state.value != VoiceState.LISTENING) stopListening = false
        if (started && busy && !talking && vstate == VoiceState.IDLE && !cardListening && pending.isEmpty() && !stopListening) {
            delay(STOP_MIC_GAP_MS)
            val free = !talking && !cardListening && app.approvals.pending.value.isEmpty()
            if (free && voice.state.value == VoiceState.IDLE) {
                listenForStop()
            }
        }
    }

    // Round 4: a new approval card is read once; with "Sesle onay" on, one whole word answers it
    // (unlocked, never money/lock).
    fun locked() = context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true

    fun stillPending(id: Int) = app.approvals.pending.value.any { it.id == id }

    fun say(
        text: String,
        then: () -> Unit = {},
    ) {
        queue.clear()
        listenAfter = false
        talking = true
        val mine = ++chain
        voice.speakLocal(text) {
            if (mine != chain) return@speakLocal
            talking = false
            if (!closed && !muted) then()
            // The reply may have arrived while the card was read.
            if (!closed && !talking && !cardListening && (!queue.isEmpty || listenAfter)) speakNext()
        }
    }

    fun listenCard(
        p: ApprovalCenter.Pending,
        retried: Boolean,
    ) {
        if (closed || muted || !stillPending(p.id)) return
        cardListening = true
        heard = ""
        voice.startListening(
            onPartial = { heard = it },
            onFinal = { text ->
                cardListening = false
                heard = text
                if (!stillPending(p.id)) return@startListening
                val kind = ApprovalLook.kind(p.tool)
                when (VoiceApproval.reply(kind, locked(), VoiceApproval.parse(text))) {
                    Outcome.ALLOW -> {
                        app.approvals.resolve(p.id, allow = true)
                        say(context.getString(R.string.voice_approval_yes))
                    }
                    Outcome.DENY -> {
                        app.approvals.resolve(p.id, allow = false)
                        say(context.getString(R.string.voice_approval_no))
                    }
                    Outcome.NEEDS_FINGER -> say(context.getString(R.string.voice_approval_money))
                    Outcome.NEEDS_UNLOCK -> say(context.getString(R.string.voice_approval_locked))
                    Outcome.ASK_AGAIN ->
                        if (!retried) {
                            say(context.getString(R.string.voice_approval_unclear)) { listenCard(p, retried = true) }
                        }
                }
            },
            onError = { cardListening = false },
        )
    }
    val card = pending.firstOrNull()
    LaunchedEffect(card?.id, started) {
        if (!started) return@LaunchedEffect
        val p = card ?: return@LaunchedEffect
        if (cardHandled == p.id) return@LaunchedEffect
        cardHandled = p.id
        if (maybeFalseCut) {
            maybeFalseCut = false
            hushed = muted
        }
        voice.cancelListening()
        val kind = ApprovalLook.kind(p.tool)
        val how =
            when {
                ApprovalLook.needsBiometric(kind) -> context.getString(R.string.voice_approval_money)
                !voiceApproval -> ""
                locked() -> context.getString(R.string.voice_approval_locked)
                else -> context.getString(R.string.voice_approval_ask)
            }
        if (muted) return@LaunchedEffect
        say("${VoiceApproval.question(p.title, p.detail)} $how".trim()) { if (voiceApproval) listenCard(p, retried = false) }
    }
    // A card answered by a tap ends the listening for it.
    LaunchedEffect(pending) {
        if (cardListening && pending.none { it.id == cardHandled }) {
            cardListening = false
            voice.cancelListening()
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            closed = true
            if (started) {
                voice.cancelListening()
                voice.stopSpeaking()
            }
        }
    }

    val displayId by app.agentScreen.displayId.collectAsState()
    val liveFrameBitmap = if (started && busy && occupied && showScreen && displayId != null && !locked()) liveFrame(app, LIVE_WIDTH) else null

    val stateCaption =
        stringResource(
            when {
                inputError == VoiceError.PERMISSION -> R.string.voice_permission
                inputError == VoiceError.NETWORK -> R.string.voice_network
                inputError != null -> R.string.voice_unavailable
                !started -> R.string.live_begin
                card != null && vstate == VoiceState.IDLE -> R.string.say_waiting
                hushed && busy -> R.string.voice_hushed
                vstate == VoiceState.LISTENING -> R.string.voice_listening
                vstate == VoiceState.SPEAKING -> R.string.voice_hush
                busy && occupied && showScreen -> R.string.voice_working
                busy -> R.string.voice_thinking
                else -> R.string.voice_tap_to_talk
            },
        )
    val shown = if (locked()) lockedRows(items) else items
    val work = rememberSmallWork(items, pending.isNotEmpty())
    val clock = jobClock(busy)

    fun stopJob() {
        sinceKey = null
        app.stopTurn()
        listen()
    }

    Box(
        Modifier
            .fillMaxSize()
            .page()
            .clickable(enabled = started && card == null, interactionSource = remember { MutableInteractionSource() }, indication = null) {
                // The microphone button starts a session. Once active, tap the surface to interrupt.
                if (vstate == VoiceState.SPEAKING) {
                    hushed = true
                    queue.clear()
                    listenAfter = false
                    voice.stopSpeaking()
                } else if (vstate != VoiceState.LISTENING) {
                    listen()
                }
            },
    ) {
        SpokenChat(
            SpokenView(
                items = shown,
                busy = busy,
                work = work,
                mood = if (vstate == VoiceState.LISTENING) BubbleMood.LISTENING else quickMood(busy, work.head),
                clock = if (busy && current.turnStartedAt > 0) jobDuration(current.turnStartedAt, clock) else null,
                voice = vstate,
                caption = stateCaption,
                heard = heard,
                aloud = !muted,
                screen = liveFrameBitmap,
                displayId = displayId,
            ),
            voice.level,
            SpokenActs(
                onMic = {
                    if (!started) {
                        listen()
                    } else {
                        when (vstate) {
                            VoiceState.LISTENING -> voice.finishListening()
                            VoiceState.SPEAKING -> if (card == null) bargeInNow(byVoice = false)
                            else -> if (card == null) listen()
                        }
                    }
                },
                onClose = onClose,
                onKeyboard = {
                    // The same chat, written: the app itself, or the small chat while the phone is locked.
                    context.startActivity(
                        if (locked()) {
                            Intent(context, AssistSheetActivity::class.java).putExtra(AssistSheetActivity.EXTRA_OWNER, true)
                        } else {
                            Intent(context, MainActivity::class.java)
                                .putExtra(MainActivity.EXTRA_TAB, Destination.CHAT.name)
                        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                    )
                    onClose()
                },
                onAloud = {
                    muted = !muted
                    hushed = muted
                    if (muted && started) {
                        queue.clear()
                        listenAfter = false
                        if (cardListening) {
                            cardListening = false
                            voice.cancelListening()
                        }
                        voice.stopSpeaking()
                    }
                },
                onStop = ::stopJob,
                onLive = {
                    // The talk goes on over other apps; this screen lets go of the microphone first.
                    chain++
                    queue.clear()
                    voice.cancelListening()
                    voice.stopSpeaking()
                    started = false
                    when {
                        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED ->
                            audioPermission.launch(Manifest.permission.RECORD_AUDIO)
                        !Settings.canDrawOverlays(context) -> {
                            Toast.makeText(context, R.string.live_open_overlay, Toast.LENGTH_LONG).show()
                            context.startActivity(
                                Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}"),
                                ),
                            )
                        }
                        else -> {
                            LiveService.start(context)
                            onClose()
                        }
                    }
                },
            ),
        ) { PendingApprovals(app.approvals) }
    }
}

private const val LIVE_WIDTH = 540
private const val FALSE_CUT_MS = 2_500L
private const val STOP_MIC_GAP_MS = 700L
private const val STOP_MIC_MAX_FAILURES = 3
