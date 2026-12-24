package dev.clavent.assistant

import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.engine.Capability
import dev.clavent.live.LiveService
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.ApprovalCountdown
import dev.clavent.policy.GrantSpan
import dev.clavent.tools.screen.ScreenChange
import dev.clavent.ui.ApprovalLook
import dev.clavent.ui.approvalEffect
import dev.clavent.ui.chat.liveFrame
import dev.clavent.ui.futures.ConfirmGate
import dev.clavent.ui.grantScopeText
import dev.clavent.ui.theme.ClaventPalette
import dev.clavent.voice.VoiceError
import dev.clavent.voice.VoiceFlow
import dev.clavent.voice.VoiceState
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Spec 2026-12-06, rounds 1-3 + Stitch 26: Clavent in the middle, what it heard on top, what it says
 * under that, the approval area, then mic · hang up · type · speaker. The behaviour is the old
 * full-screen voice mode; only the drawing moved to [VoiceConversationStitch].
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
    val level by voice.level.collectAsState()
    val items by app.chat.items.collectAsState()
    val busy by app.chat.busy.collectAsState()
    val narration by app.settings.narration.collectAsState()
    val showScreen by app.settings.voiceShowScreen.collectAsState()
    val pending by app.approvals.pending.collectAsState()
    val voiceApproval by app.settings.voiceApproval.collectAsState()
    val bargeIn by app.settings.bargeIn.collectAsState()
    val capabilityPicks by app.settings.capabilityPicks.collectAsState()
    val occupied by app.agentScreen.occupied.collectAsState()
    val noticeState by app.approvals.notice.collectAsState()
    val actives by app.approvals.grantsStore.actives.collectAsState()

    var cardHandled by remember { mutableStateOf<Int?>(null) }
    var cardListening by remember { mutableStateOf(false) }
    var started by remember { mutableStateOf(false) }
    var inputError by remember { mutableStateOf<VoiceError?>(null) }
    var heard by remember { mutableStateOf("") }
    var said by remember { mutableStateOf("") }
    var sinceKey by remember { mutableStateOf<String?>(null) }
    var waitingSince by remember { mutableStateOf<Int?>(null) }
    var completedReply by remember { mutableStateOf<String?>(null) }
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

    val audioPermission = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) started = true else inputError = VoiceError.PERMISSION
    }

    fun listen(fresh: Boolean = true) {
        if (closed) return
        if (!started) {
            if (context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED) {
                started = true
            } else {
                audioPermission.launch(android.Manifest.permission.RECORD_AUDIO)
            }
            return
        }
        heard = ""
        inputError = null
        if (fresh) listenSince = android.os.SystemClock.elapsedRealtime()

        // Nothing was said: a false interruption goes on with the reply, otherwise the talk stays open for 10 s.
        fun nothingHeard() {
            heard = ""
            when {
                maybeFalseCut -> maybeFalseCut = false
                closed || app.approvals.pending.value.isNotEmpty() -> Unit
                !VoiceFlow.silenceEnds(android.os.SystemClock.elapsedRealtime() - listenSince) -> listen(fresh = false)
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
                        completedReply = null
                        said = ""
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
        said = next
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
                completedReply = failure ?: reply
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
    fun locked() = context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
    fun stillPending(id: Int) = app.approvals.pending.value.any { it.id == id }

    fun say(
        text: String,
        then: () -> Unit = {},
    ) {
        queue.clear()
        listenAfter = false
        talking = true
        said = text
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
                    Outcome.ASK_AGAIN -> if (!retried) {
                        say(context.getString(R.string.voice_approval_unclear)) { listenCard(p, retried = true) }
                    }
                }
            },
            onError = { cardListening = false },
        )
    }
    val card = pending.firstOrNull()
    val scope = rememberCoroutineScope()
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

    val look =
        when {
            vstate == VoiceState.LISTENING -> VoiceLook.LISTEN
            vstate == VoiceState.SPEAKING -> VoiceLook.TALK
            busy && occupied && showScreen -> VoiceLook.WORK
            busy -> VoiceLook.THINK
            else -> VoiceLook.IDLE
        }
    val room by animateFloatAsState(if (busy && occupied && showScreen) 1f else 0f, tween(1100), label = "room")
    val statuses = sinceKey?.let { VoiceNarration.statuses(items, it, finished = false) }.orEmpty()
    val displayId by app.agentScreen.displayId.collectAsState()
    val liveFrameBitmap = if (started && busy && occupied && showScreen && displayId != null && !locked()) liveFrame(app, LIVE_WIDTH) else null

    // Stitch 26 header facts: the STT source pill and the elapsed time, both from real state.
    val startTime = remember(started) { android.os.SystemClock.elapsedRealtime() }
    var elapsedMs by remember { mutableLongStateOf(0L) }
    LaunchedEffect(started) {
        while (started) {
            elapsedMs = android.os.SystemClock.elapsedRealtime() - startTime
            delay(ELAPSED_TICK_MS)
        }
    }
    val totalSeconds = elapsedMs / MILLIS_PER_SECOND
    val elapsedLabel = String.format(
        Locale.ROOT,
        "%02d:%02d",
        totalSeconds / SECONDS_PER_MINUTE,
        totalSeconds % SECONDS_PER_MINUTE,
    )
    val sttPick = capabilityPicks.pick(Capability.SPEECH_TO_TEXT)
    val sttName =
        if (sttPick == null) {
            stringResource(R.string.voice_stt_local)
        } else {
            app.dshProviders.catalog().definitions().firstOrNull { it.id == sttPick.provider }?.displayName
                ?: stringResource(R.string.voice_stt_remote)
        }
    val languageName = Locale.getDefault().getDisplayLanguage().replaceFirstChar { it.uppercase(Locale.getDefault()) }
    val sttLabel = stringResource(R.string.voice_stt_label, languageName, sttName)

    // The approval card's countdown ticks like the chat sheet's did.
    var approvalTick by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(card?.id) {
        while (card != null) {
            approvalTick = System.currentTimeMillis()
            delay(APPROVAL_TICK_MS)
        }
    }

    val stateCaption =
        stringResource(
            when {
                inputError == VoiceError.PERMISSION -> R.string.voice_permission
                inputError == VoiceError.NETWORK -> R.string.voice_network
                inputError != null -> R.string.voice_unavailable
                !started -> R.string.live_begin
                hushed && busy -> R.string.voice_hushed
                look == VoiceLook.LISTEN -> R.string.voice_listening
                look == VoiceLook.WORK -> R.string.voice_working
                look == VoiceLook.THINK -> R.string.voice_thinking
                look == VoiceLook.TALK -> R.string.voice_hush
                else -> R.string.voice_tap_to_talk
            },
        )
    val listeningNow = vstate == VoiceState.LISTENING || cardListening || stopListening
    val lastReply = remember(items, sinceKey, look, completedReply) {
        if (look == VoiceLook.TALK) {
            null
        } else {
            sinceKey?.let { VoiceNarration.reply(items, it) } ?: completedReply
        }
    }

    var selectedGrantSpan by remember(card?.id) { mutableStateOf(card?.options?.firstOrNull() ?: GrantSpan.ONCE) }
    var quietAfter by remember(card?.id) { mutableStateOf(false) }
    var biometricChecking by remember(card?.id) { mutableStateOf(false) }
    val approvalUi = card?.let { p ->
        val kind = ApprovalLook.kind(p.tool)
        val secondsLeft = (ApprovalCountdown.remainingMs(p.startedAt, approvalTick) / MILLIS_PER_SECOND).toInt()
        VoiceApprovalUi(
            title = p.title,
            detail = p.detail,
            effectText = approvalEffect(kind)?.let { stringResource(it) },
            scopeLine = p.scope?.let { sc ->
                val text = grantScopeText(sc)
                if (text.isBlank()) null else stringResource(R.string.grant_scope_line, text)
            },
            options = p.options.ifEmpty { listOf(GrantSpan.ONCE) },
            selectedSpan = selectedGrantSpan,
            needsBiometric = ApprovalLook.needsBiometric(kind),
            quietable = ApprovalLook.quietable(kind),
            quietAfter = quietAfter,
            timeLeftLabel = stringResource(R.string.approval_time_left, secondsLeft),
            timeLeftFraction = ApprovalCountdown.remainingFraction(p.startedAt, approvalTick),
            rejectLabel = stringResource(R.string.approve_deny),
        )
    }

    // The screen-changed notice, as in PendingApprovals: only with no card waiting, gone after 20 s.
    LaunchedEffect(noticeState?.id) {
        val n = noticeState ?: return@LaunchedEffect
        val left = ApprovalCenter.NOTICE_MS - (System.currentTimeMillis() - n.at)
        if (left > 0) delay(left)
        app.approvals.clearNotice(n.id)
    }
    val noticeUi = noticeState
        ?.takeIf { card == null && ApprovalCenter.noticeVisible(it, System.currentTimeMillis()) }
        ?.let { n ->
            val c = n.change
            val why =
                when (c.why) {
                    ScreenChange.Why.OTHER_APP ->
                        (c.appLabel ?: c.pkg)?.let { stringResource(R.string.screen_changed_other_app, it) }
                            ?: stringResource(R.string.screen_changed_other_app_unknown)
                    ScreenChange.Why.GONE -> stringResource(R.string.screen_changed_gone)
                    ScreenChange.Why.DIFFERENT -> stringResource(R.string.screen_changed_different)
                }
            VoiceNoticeUi(
                title = stringResource(
                    if (c.sending) R.string.screen_changed_title_send else R.string.screen_changed_title,
                ),
                body = why,
                hint = stringResource(R.string.screen_changed_next),
            )
        }

    // ADR-0064: an active scoped grant stays visible with one-tap revoke, as above the composer.
    val activeGrant = if (card == null) actives.firstOrNull() else null
    val grantChipUi = activeGrant?.let { rec ->
        val left = rec.expiresAt?.let { ((it - System.currentTimeMillis()) / GRANT_MINUTE_MS).coerceAtLeast(0L) }
        val span =
            when {
                rec.expiresAt == null -> stringResource(R.string.grants_never)
                left != null && left < 1 -> stringResource(R.string.grants_remaining_min, 1)
                left != null -> stringResource(R.string.grants_remaining_min, left.toInt())
                else -> stringResource(R.string.grants_never)
            }
        val who = rec.targetLabel ?: rec.pkgLabel ?: rec.pkg
        VoiceGrantChipUi(text = "$who · $span", revokeLabel = stringResource(R.string.grants_revoke))
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(ClaventPalette.space)
            .clickable(enabled = started && card == null, interactionSource = remember { MutableInteractionSource() }, indication = null) {
                // The microphone button starts a session. Once active, tap the surface to interrupt.
                if (vstate == VoiceState.SPEAKING) {
                    hushed = true
                    queue.clear()
                    listenAfter = false
                    voice.stopSpeaking()
                } else if (vstate != VoiceState.LISTENING) listen()
            },
    ) {
        VoiceConversationStitch(
            state = VoiceConversationUiState(
                sttLabel = sttLabel,
                elapsedLabel = if (started) elapsedLabel else stringResource(R.string.live_ready),
                liveTranscript = if (started) heard else stringResource(R.string.live_greeting),
                spokenText = said.takeIf { it.isNotBlank() && look == VoiceLook.TALK },
                isListening = started && listeningNow,
                stateCaption = stateCaption,
                statusLines = statuses.map { VoiceStatusUi(it.text, it.result) },
                orbLevel = level,
                orbState = if (!started) VoiceOrbState.IDLE else when (look) {
                    VoiceLook.LISTEN -> VoiceOrbState.LISTENING
                    VoiceLook.TALK -> VoiceOrbState.SPEAKING
                    VoiceLook.THINK, VoiceLook.WORK -> VoiceOrbState.THINKING
                    VoiceLook.IDLE -> VoiceOrbState.IDLE
                },
                room = room,
                liveFrame = liveFrameBitmap,
                displayId = displayId,
                lastReply = lastReply,
                approval = if (started) approvalUi else null,
                notice = if (started) noticeUi else null,
                grantChip = if (started) grantChipUi else null,
                micActive = started && listeningNow,
                spokenRepliesOn = !muted,
            ),
            actions = VoiceConversationActions(
                onMicToggle = {
                    if (!started) listen() else when (vstate) {
                        VoiceState.LISTENING -> voice.finishListening()
                        VoiceState.SPEAKING -> if (card == null) bargeInNow(byVoice = false)
                        else -> if (card == null) listen()
                    }
                },
                onHangUp = { onClose() },
                onKeyboard = {
                    val intent = Intent(context, AssistSheetActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(AssistSheetActivity.EXTRA_OWNER, true)
                    context.startActivity(intent)
                    onClose()
                },
                onSpeakerToggle = {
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
                onApprovalSpanChange = { span -> selectedGrantSpan = span },
                onQuietChange = { quiet -> quietAfter = quiet },
                onApprove = {
                    val p = card ?: return@VoiceConversationActions
                    val kind = ApprovalLook.kind(p.tool)
                    if (ApprovalLook.needsBiometric(kind)) {
                        // Money and lock: the fingerprint (or the phone PIN) is the yes, as in the chat sheet.
                        val activity = context as? ComponentActivity
                        if (activity == null) {
                            say(context.getString(R.string.voice_approval_money))
                        } else if (!biometricChecking) {
                            biometricChecking = true
                            scope.launch {
                                val title = context.getString(R.string.approval_fingerprint_title)
                                val ok = ConfirmGate.confirm(activity, title, p.title)
                                biometricChecking = false
                                if (ok) app.approvals.resolve(p.id, true, verified = true)
                            }
                        }
                    } else {
                        app.approvals.resolve(p.id, true, quietAfter, grantSpan = selectedGrantSpan)
                    }
                },
                onReject = { card?.let { app.approvals.resolve(it.id, false) } },
                onDismissNotice = { noticeState?.let { app.approvals.clearNotice(it.id) } },
                onRevokeGrant = { activeGrant?.let { app.approvals.grantsStore.revoke(it.id) } },
                onLive = {
                    // The talk goes on over other apps; this screen lets go of the microphone first.
                    chain++
                    queue.clear()
                    voice.cancelListening()
                    voice.stopSpeaking()
                    started = false
                    when {
                        context.checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != android.content.pm.PackageManager.PERMISSION_GRANTED ->
                            audioPermission.launch(android.Manifest.permission.RECORD_AUDIO)
                        !android.provider.Settings.canDrawOverlays(context) -> {
                            android.widget.Toast.makeText(context, R.string.live_open_overlay, android.widget.Toast.LENGTH_LONG).show()
                            context.startActivity(
                                Intent(
                                    android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    android.net.Uri.parse("package:${context.packageName}"),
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
        )
    }
}

private const val LIVE_WIDTH = 540
private const val FALSE_CUT_MS = 2_500L
private const val STOP_MIC_GAP_MS = 700L
private const val STOP_MIC_MAX_FAILURES = 3
private const val ELAPSED_TICK_MS = 1_000L
private const val MILLIS_PER_SECOND = 1_000L
private const val SECONDS_PER_MINUTE = 60L
private const val APPROVAL_TICK_MS = 250L
private const val GRANT_MINUTE_MS = 60_000L
