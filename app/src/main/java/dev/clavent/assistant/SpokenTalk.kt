package dev.clavent.assistant

import androidx.annotation.StringRes
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import dev.clavent.R
import dev.clavent.chat.ChatItem
import dev.clavent.policy.ApprovalCenter
import dev.clavent.ui.ApprovalLook
import dev.clavent.voice.VoiceController
import dev.clavent.voice.VoiceError
import dev.clavent.voice.VoiceFlow
import dev.clavent.voice.VoiceState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** The ear and the mouth of the talk; on the phone [VoiceController]. */
internal interface TalkVoice {
    val state: StateFlow<VoiceState>
    val speechDetected: Boolean
    var onBargeIn: (() -> Unit)?
    var onSpeechCut: (() -> Unit)?

    fun startListening(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (VoiceError) -> Unit,
    )

    fun finishListening()

    fun cancelListening()

    fun speak(
        text: String,
        onDone: () -> Unit,
    )

    /** Read by the phone itself, word for word: an approval card is never reworded. */
    fun speakLocal(
        text: String,
        onDone: () -> Unit,
    )

    fun stopSpeaking()

    fun endSpeech()
}

/** The chat and the phone around the talk. */
internal interface TalkDesk {
    val items: StateFlow<List<ChatItem>>
    val busy: StateFlow<Boolean>
    val pending: StateFlow<List<ApprovalCenter.Pending>>
    val narration: StateFlow<Narration>
    val voiceApproval: StateFlow<Boolean>
    val bargeIn: StateFlow<Boolean>

    fun mayHear(): Boolean

    fun askToHear()

    fun locked(): Boolean

    fun send(text: String)

    fun stop()

    fun resolve(
        id: Int,
        allow: Boolean,
    )

    fun words(
        @StringRes id: Int,
    ): String

    fun close()

    /** Milliseconds that never jump. */
    fun now(): Long
}

/**
 * The spoken chat's loop: hears, sends, reads the reply sentence by sentence and opens the microphone again (hands-free).
 * An approval card is read once and may be answered with one whole word; while a job runs a stop word ends it.
 * [run] is its life; the screen only shows what stands here.
 */
internal class SpokenTalk(
    private val voice: TalkVoice,
    private val desk: TalkDesk,
) {
    var started by mutableStateOf(false)
        private set
    var heard by mutableStateOf("")
        private set
    var error by mutableStateOf<VoiceError?>(null)
        private set

    /** The user silenced the replies; [hushed]: only the one being read. */
    var muted by mutableStateOf(false)
        private set
    var hushed by mutableStateOf(false)
        private set

    private var cardHandled: Int? = null
    private var cardListening by mutableStateOf(false)
    private var sinceKey by mutableStateOf<String?>(null)
    private var waitingSince by mutableStateOf<Int?>(null)
    private var talking by mutableStateOf(false)

    // The user's voice cut Clavent off and nothing has been understood yet (a cough, a door): the reply may go on.
    private var maybeFalseCut by mutableStateOf(false)
    private val spoken = SpokenTurn()
    private val queue = SpeechQueue()

    // Every chain of spoken lines has a number; a line that ends late must not continue a chain that was replaced.
    private var chain = 0
    private var listenSince = 0L

    // "Tamam Clavent" after a request: answer it, then close.
    private var lastTurn = false
    private var listenAfter = false
    private var closed = false
    private var stopMicOff = false
    private var stopListening = false
    private var stopFailures = 0

    suspend fun run(autoListen: Boolean): Nothing =
        coroutineScope {
            voice.onSpeechCut = {
                hushed = true
                queue.clear()
                listenAfter = false
                maybeFalseCut = false
            }
            if (autoListen) listen()
            each(snapshotFlow { started }) { if (started && desk.pending.value.isEmpty()) listen() }
            each(combine(desk.items, snapshotFlow { waitingSince }, ::Pair)) { findTurn() }
            each(combine(desk.items, desk.busy, snapshotFlow { sinceKey to maybeFalseCut }, ::Triple)) { readOn() }
            each(combine(desk.bargeIn, snapshotFlow { started }, ::Pair)) { (on, live) ->
                voice.onBargeIn = if (on && live) ({ bargeIn(byVoice = true) }) else null
            }
            // Some recognisers send only a final transcript. Respect speech onset even without partial words.
            each(snapshotFlow { maybeFalseCut }) {
                if (!maybeFalseCut) return@each
                delay(FALSE_CUT_MS)
                if (!voice.speechDetected) maybeFalseCut = false
            }
            each(
                combine(
                    snapshotFlow { Triple(started, talking, cardListening) },
                    desk.busy,
                    voice.state,
                    desk.pending.map { it.isEmpty() },
                ) { mine, busy, state, free -> listOf(mine, busy, state, free) },
            ) { keepStopMic() }
            each(combine(desk.pending.map { it.firstOrNull()?.id }, snapshotFlow { started }, ::Pair)) { readCard() }
            // A card answered by a tap ends the listening for it.
            each(desk.pending) { waiting ->
                if (cardListening && waiting.none { it.id == cardHandled }) {
                    cardListening = false
                    voice.cancelListening()
                }
            }
            awaitCancellation()
        }

    /** The screen is gone: nothing may listen or speak any more. */
    fun end() {
        closed = true
        voice.onBargeIn = null
        voice.onSpeechCut = null
        if (started) quiet()
    }

    /** The microphone may be used now. */
    fun allowed(granted: Boolean) {
        if (granted) started = true else error = VoiceError.PERMISSION
    }

    fun onMic() {
        when {
            !started -> listen()
            voice.state.value == VoiceState.LISTENING -> voice.finishListening()
            desk.pending.value.isNotEmpty() -> Unit
            voice.state.value == VoiceState.SPEAKING -> bargeIn(byVoice = false)
            else -> listen()
        }
    }

    /** A touch anywhere: hush the reply, or talk. */
    fun onSurface() {
        when (voice.state.value) {
            VoiceState.SPEAKING -> {
                hushed = true
                dropQueue()
                voice.stopSpeaking()
            }
            VoiceState.LISTENING -> Unit
            else -> listen()
        }
    }

    fun onAloud() {
        muted = !muted
        hushed = muted
        if (!muted || !started) return
        dropQueue()
        if (cardListening) {
            cardListening = false
            voice.cancelListening()
        }
        voice.stopSpeaking()
    }

    /** The job was stopped by a button: its reply is not waited for. */
    fun onStopped() {
        sinceKey = null
        listen()
    }

    /** The talk goes on elsewhere: let go of the microphone and the speaker, but stay ready. */
    fun handOver() {
        chain++
        queue.clear()
        quiet()
        started = false
    }

    private fun quiet() {
        voice.cancelListening()
        voice.stopSpeaking()
    }

    private fun dropQueue() {
        queue.clear()
        listenAfter = false
    }

    private fun listen(fresh: Boolean = true) {
        if (closed) return
        if (!started) {
            if (desk.mayHear()) started = true else desk.askToHear()
            return
        }
        heard = ""
        error = null
        if (fresh) listenSince = desk.now()
        voice.startListening(
            onPartial = { heard = it },
            onFinal = ::onHeard,
            onError = { e ->
                if (e == VoiceError.SILENCE) {
                    nothingHeard()
                } else {
                    heard = ""
                    error = e
                    maybeFalseCut = false
                }
            },
        )
    }

    // Nothing was said: a false interruption goes on with the reply, otherwise the talk stays open for 10 s.
    private fun nothingHeard() {
        heard = ""
        when {
            maybeFalseCut -> maybeFalseCut = false
            closed || desk.pending.value.isNotEmpty() -> Unit
            !VoiceFlow.silenceEnds(desk.now() - listenSince) -> listen(fresh = false)
        }
    }

    private fun onHeard(text: String) {
        val take = VoiceFlow.heard(text)
        when {
            text.isBlank() -> nothingHeard()
            take.ended && take.text.isBlank() -> desk.close()
            else -> {
                heard = take.text
                hushed = muted
                chain++
                talking = false
                spoken.reset()
                dropQueue()
                maybeFalseCut = false
                sinceKey = null
                if (VoiceNarration.isStop(take.text)) {
                    desk.stop()
                    listen()
                } else {
                    lastTurn = take.ended
                    waitingSince = desk.items.value.size
                    desk.send(VoiceNarration.prefix(take.text))
                }
            }
        }
    }

    // One queue, one chain: lines are spoken in order; after the reply the microphone opens again (hands-free).
    private fun speakNext() {
        if (hushed || closed) {
            talking = false
            if (!queue.interrupted) dropQueue()
            return
        }
        val next = queue.next()
        if (next == null) {
            talking = false
            // Between two sentences of a reply still being written the speech session stays; here it is over.
            if (sinceKey == null) voice.endSpeech()
            if (listenAfter) {
                listenAfter = false
                if (lastTurn) desk.close() else listen()
            }
            return
        }
        talking = true
        val mine = ++chain
        voice.speak(next) { if (mine == chain) speakNext() }
    }

    // The message just sent: its user item marks where this turn's lines start.
    private fun findTurn() {
        val from = waitingSince ?: return
        desk.items.value.drop(from).firstOrNull { it is ChatItem.User }?.let {
            sinceKey = it.key
            waitingSince = null
        }
    }

    // Sentences as the model writes them; the narration level decides about status lines (SpokenTurn).
    private fun readOn() {
        if (maybeFalseCut) return
        if (queue.interrupted) {
            // Nobody spoke after all: go on with the sentence that was cut.
            queue.resume()
            hushed = muted
            if (voice.state.value == VoiceState.LISTENING) voice.cancelListening()
        }
        val items = desk.items.value
        val key = sinceKey
        if (key != null) {
            val ended = !desk.busy.value && waitingSince == null
            val failure = if (ended) VoiceNarration.failure(items, key) else null
            val over = failure != null || (ended && VoiceNarration.reply(items, key) != null)
            val lines = spoken.next(items, key, desk.narration.value, finished = over) + listOfNotNull(failure)
            if (!hushed) queue.add(lines)
            if (over) {
                sinceKey = null
                listenAfter = !hushed
            }
        }
        goOn()
        // A tool runs now: the reply is not being written, so the microphone and the audio go back.
        if (!talking && items.lastOrNull() !is ChatItem.Assistant) voice.endSpeech()
    }

    private fun goOn() {
        val more = !queue.isEmpty || listenAfter
        if (more && !talking && !cardListening) speakNext()
    }

    // ADR-0054: talking over Clavent hushes it like a tap and opens the microphone
    // (an approval card's own listening wins).
    private fun bargeIn(byVoice: Boolean) {
        if (closed || desk.pending.value.isNotEmpty()) return
        hushed = true
        if (byVoice) queue.interrupt() else dropQueue()
        maybeFalseCut = byVoice
        voice.stopSpeaking()
        if (voice.state.value != VoiceState.LISTENING) listen()
    }

    // Device check 3.12: while a job runs and Clavent is quiet the mic stays open for a stop word ("dur", "iptal"); other
    // words are shown but not sent. A recogniser that keeps failing fast (not silence) turns this off for good.
    private suspend fun keepStopMic() {
        // A spoken line cancels the take without a callback: without this the stop word was never heard again.
        if (voice.state.value != VoiceState.LISTENING) stopListening = false
        if (stopListening || !stopMicFree()) return
        delay(STOP_MIC_GAP_MS)
        if (stopMicFree()) listenForStop()
    }

    private fun stopMicFree(): Boolean {
        val quiet = !talking && !cardListening && voice.state.value == VoiceState.IDLE
        val wanted = started && !closed && !stopMicOff
        return wanted && quiet && desk.busy.value && desk.pending.value.isEmpty()
    }

    private fun listenForStop() {
        stopListening = true
        voice.startListening(
            onPartial = { heard = it },
            onFinal = { text ->
                stopListening = false
                heard = text
                if (VoiceNarration.isStop(text)) {
                    sinceKey = null
                    desk.stop()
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

    // Round 4: a new approval card is read once; with "Sesle onay" on, one whole word answers it
    // (unlocked, never money/lock).
    private fun readCard() {
        val card = desk.pending.value.firstOrNull() ?: return
        if (!started || cardHandled == card.id) return
        cardHandled = card.id
        if (maybeFalseCut) {
            maybeFalseCut = false
            hushed = muted
        }
        voice.cancelListening()
        val byVoice = desk.voiceApproval.value
        val how =
            when {
                ApprovalLook.needsBiometric(ApprovalLook.kind(card.tool)) -> desk.words(R.string.voice_approval_money)
                !byVoice -> ""
                desk.locked() -> desk.words(R.string.voice_approval_locked)
                else -> desk.words(R.string.voice_approval_ask)
            }
        if (muted) return
        say("${VoiceApproval.question(card.title, card.detail)} $how".trim()) { if (byVoice) listenCard(card, retried = false) }
    }

    private fun say(
        text: String,
        then: () -> Unit = {},
    ) {
        dropQueue()
        talking = true
        val mine = ++chain
        voice.speakLocal(text) {
            if (mine != chain) return@speakLocal
            talking = false
            if (closed) return@speakLocal
            if (!muted) then()
            // The reply may have arrived while the card was read.
            goOn()
        }
    }

    private fun waits(id: Int) = desk.pending.value.any { it.id == id }

    private fun listenCard(
        card: ApprovalCenter.Pending,
        retried: Boolean,
    ) {
        if (closed || muted || !waits(card.id)) return
        cardListening = true
        heard = ""
        voice.startListening(
            onPartial = { heard = it },
            onFinal = { text ->
                cardListening = false
                heard = text
                if (waits(card.id)) answer(card, text, retried)
            },
            onError = { cardListening = false },
        )
    }

    private fun answer(
        card: ApprovalCenter.Pending,
        text: String,
        retried: Boolean,
    ) {
        when (VoiceApproval.reply(ApprovalLook.kind(card.tool), desk.locked(), VoiceApproval.parse(text))) {
            Outcome.ALLOW -> {
                desk.resolve(card.id, allow = true)
                say(desk.words(R.string.voice_approval_yes))
            }
            Outcome.DENY -> {
                desk.resolve(card.id, allow = false)
                say(desk.words(R.string.voice_approval_no))
            }
            Outcome.NEEDS_FINGER -> say(desk.words(R.string.voice_approval_money))
            Outcome.NEEDS_UNLOCK -> say(desk.words(R.string.voice_approval_locked))
            Outcome.ASK_AGAIN -> if (!retried) say(desk.words(R.string.voice_approval_unclear)) { listenCard(card, retried = true) }
        }
    }

    private fun <T> CoroutineScope.each(
        changes: Flow<T>,
        act: suspend (T) -> Unit,
    ) {
        launch { changes.distinctUntilChanged().collectLatest(act) }
    }

    private companion object {
        const val FALSE_CUT_MS = 2_500L
        const val STOP_MIC_GAP_MS = 700L
        const val STOP_MIC_MAX_FAILURES = 3
    }
}

internal class PhoneTalkVoice(private val voice: VoiceController) : TalkVoice {
    override val state get() = voice.state
    override val speechDetected get() = voice.speechDetected
    override var onBargeIn by voice::onBargeIn
    override var onSpeechCut by voice::onSpeechCut

    override fun startListening(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (VoiceError) -> Unit,
    ) = voice.startListening(onPartial, onFinal, onError)

    override fun finishListening() = voice.finishListening()

    override fun cancelListening() = voice.cancelListening()

    override fun speak(
        text: String,
        onDone: () -> Unit,
    ) = voice.speak(text, hold = true, onDone)

    override fun speakLocal(
        text: String,
        onDone: () -> Unit,
    ) = voice.speakLocal(text, onDone = onDone)

    override fun stopSpeaking() = voice.stopSpeaking()

    override fun endSpeech() = voice.endSpeech()
}
