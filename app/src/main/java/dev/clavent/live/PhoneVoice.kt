package dev.clavent.live

import dev.clavent.assistant.SpeechQueue
import dev.clavent.mcp.Effect
import dev.clavent.voice.VoiceError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The phone's own microphone and voice, as the live talk needs them. All calls and callbacks on the main thread. */
interface PhoneSpeech {
    fun listen(
        onPartial: (String) -> Unit,
        onFinal: (String) -> Unit,
        onError: (VoiceError) -> Unit,
    )

    fun stopListening()

    /** What else the last take may have been. */
    val alternatives: List<String> get() = emptyList()

    /** Somebody speaks into the open microphone, understood or not yet. */
    val speechDetected: Boolean

    /** [exact]: the words must be read as they are, never reworded by a voice service. More may follow. */
    fun speak(
        text: String,
        exact: Boolean,
        onDone: () -> Unit,
    )

    /** Nothing follows: the audio goes back to the phone. */
    fun endSpeech()

    fun stopSpeaking()
}

/** What the phone says by itself, in the user's language. */
data class PhoneLines(val taken: String, val failed: String)

/**
 * The live talk without a voice service (ADR-0105): the phone hears and speaks, every request goes to Clavent as one
 * call. They take turns with the sound: the microphone is open whenever Clavent is not speaking, also while it works.
 *
 * It is the session's [LiveProvider] and its [LivePlayer], because both share one microphone and one loudspeaker.
 */
@Suppress("TooManyFunctions") // One microphone, one loudspeaker, one owner.
class PhoneVoice(
    private val scope: CoroutineScope,
    private val speech: PhoneSpeech,
    private val lines: PhoneLines,
) : LiveProvider, LivePlayer {
    /** Everything given to the loudspeaker has been heard. */
    var onQuiet: () -> Unit = {}

    /** Takes a spoken answer to an approval card; true when the words were for the card. */
    var cardAnswer: ((String) -> Boolean)? = null

    /** Gives words to the request that is running now; true when it took them. */
    var join: (String, List<String>) -> Boolean = { _, _ -> false }
    private var others = emptyList<String>()

    private var link: Link? = null
    private var nextId = 0

    private val queue = SpeechQueue()

    /** Read before the queue: a card's question. */
    private var aside: Pair<String, () -> Unit>? = null
    private var talking = false
    private var chain = 0

    private var listening = false
    private var take = 0
    private var wordsHeard = false
    private var failures = 0
    private var lost = 0
    private var reopen: Job? = null
    private var doubt: Job? = null
    private var muted = false

    override suspend fun open(start: LiveStart): LiveLink {
        link?.close()
        failures = 0
        queue.clear()
        return Link().also {
            link = it
            openEar()
        }
    }

    fun mute(on: Boolean) {
        muted = on
        if (on) closeEar() else openEar()
    }

    /** [reallyOpen]: the phone's microphone is open now. Called about once a second. */
    fun check(reallyOpen: Boolean) {
        lost = if (listening && !reallyOpen) lost + 1 else 0
        if (lost < LOST_CHECKS) return
        lost = 0
        take++
        nothing()
    }

    /** Reads [text] before anything else that waits, exactly as it is. */
    fun readAside(
        text: String,
        then: () -> Unit = {},
    ) {
        aside = text to then
        chain++
        if (talking) speech.stopSpeaking()
        talking = false
        // The cut sentence is said again after the question.
        queue.interrupt()
        queue.resume()
        speakNext()
    }

    // Loudspeaker

    override fun play(
        item: String,
        pcm: ByteArray,
    ) = Unit

    override fun say(
        item: String,
        text: String,
    ) {
        queue.add(listOf(text))
        if (!talking) speakNext()
    }

    override fun cut(): Long {
        aside = null
        queue.interrupt()
        talking = false
        chain++
        speech.stopSpeaking()
        openEar()
        doubt?.cancel()
        doubt =
            scope.launch {
                delay(FALSE_CUT_MS)
                if (!queue.interrupted || wordsHeard || speech.speechDetected) return@launch
                closeEar()
                nothing()
            }
        return 0
    }

    /** The phone took the loudspeaker away (a call, another app): what was still to be said is dropped. */
    fun silenced() {
        if (!talking) return
        chain++
        talking = false
        aside = null
        queue.clear()
        onQuiet()
        after(GAP_MS)
    }

    override fun resume(): Boolean {
        if (!queue.interrupted) return false
        queue.resume()
        if (queue.isEmpty) return false
        speakNext()
        return talking
    }

    private fun speakNext() {
        // The user is in the middle of a sentence: speaking now would throw their words away.
        if (link == null || (listening && wordsHeard)) return
        val first = aside
        aside = null
        val text = first?.first ?: queue.next()
        if (text == null) {
            val spoke = talking
            talking = false
            speech.endSpeech()
            if (spoke) onQuiet()
            openEar()
            return
        }
        closeEar()
        talking = true
        val mine = ++chain
        speech.speak(text, exact = first != null) {
            if (mine != chain) return@speak
            first?.second?.invoke()
            if (mine == chain) speakNext()
        }
    }

    // Microphone

    private fun openEar() {
        if (link == null || muted || talking || listening) return
        reopen?.cancel()
        listening = true
        wordsHeard = false
        val mine = ++take
        speech.listen(
            onPartial = { if (mine == take) hearing(it) },
            onFinal = { if (mine == take) heard(it) },
            onError = { if (mine == take) deaf(it) },
        )
    }

    private fun closeEar() {
        reopen?.cancel()
        if (!listening) return
        listening = false
        take++
        speech.stopListening()
    }

    private fun hearing(text: String) {
        if (text.isBlank()) return
        if (!wordsHeard) link?.tell(LiveEvent.UserSpeaking)
        wordsHeard = true
        link?.tell(LiveEvent.UserSaid(text, final = false))
    }

    private fun heard(text: String) {
        failures = 0
        listening = false
        others = speech.alternatives
        if (text.isBlank()) return nothing()
        if (cardAnswer?.invoke(text) == true) {
            link?.tell(LiveEvent.FalseStart)
        } else {
            // A cut reply is over; sentences that waited for the user to finish are still said.
            if (queue.interrupted) queue.clear()
            link?.tell(LiveEvent.UserSaid(text, final = true))
        }
        after(GAP_MS)
    }

    private fun nothing() {
        listening = false
        wordsHeard = false
        link?.tell(LiveEvent.FalseStart)
        after(GAP_MS)
    }

    private fun deaf(error: VoiceError) {
        if (error == VoiceError.SILENCE) {
            failures = 0
            return nothing()
        }
        listening = false
        wordsHeard = false
        link?.tell(LiveEvent.FalseStart)
        failures++
        when {
            error == VoiceError.PERMISSION -> link?.tell(LiveEvent.Failed(LiveFailure.AUTH))
            failures >= MAX_FAILURES -> link?.tell(LiveEvent.Failed(LiveFailure.NETWORK))
            else -> after(GAP_MS shl failures)
        }
    }

    /** What waits to be said goes first; then the microphone opens again. */
    private fun after(ms: Long) {
        wordsHeard = false
        reopen?.cancel()
        reopen =
            scope.launch {
                delay(ms)
                if (talking || queue.interrupted) return@launch openEar()
                if (aside != null || !queue.isEmpty) speakNext() else openEar()
            }
    }

    private inner class Link : LiveLink {
        private val out = Channel<LiveEvent>(Channel.UNLIMITED)
        override val events: ReceiveChannel<LiveEvent> = out

        /** Clavent keeps the conversation itself, whatever happens to the microphone. */
        override val resumed = true

        /** Calls of which something was already said. */
        private val spoken = HashSet<String>()

        fun tell(event: LiveEvent) {
            out.trySend(event)
        }

        override fun send(command: LiveCommand): Boolean {
            if (link !== this) return false
            when (command) {
                is LiveCommand.Ask ->
                    if (!join(command.text, others)) {
                        val id = "ask-${++nextId}"
                        tell(LiveEvent.Call(LiveCall(id, ASK, JsonObject(mapOf(TEXT to JsonPrimitive(command.text), OTHERS to JsonArray(others.map(::JsonPrimitive)))))))
                    }
                is LiveCommand.Line -> {
                    spoken += command.callId
                    tell(LiveEvent.Speech(command.callId, command.text))
                }
                is LiveCommand.Result -> finished(command)
                else -> Unit
            }
            return true
        }

        /** The answer was said line by line. Only an end without a word needs one from the phone. */
        private fun finished(result: LiveCommand.Result) {
            val word =
                when {
                    spoken.remove(result.callId) -> null
                    result.effect == Effect.NEEDS_USER -> lines.taken.takeIf { result.text.startsWith(LiveText.TAKEN) }
                    result.effect == Effect.FAILED || result.text.startsWith(LiveText.FAILED) -> lines.failed
                    else -> null
                }
            if (word != null) tell(LiveEvent.Speech(result.callId, word))
            tell(LiveEvent.TurnDone)
        }

        override fun close() {
            out.close()
            if (link !== this) return
            link = null
            closeEar()
            aside = null
            queue.clear()
            chain++
            talking = false
            speech.stopSpeaking()
        }
    }

    companion object {
        /** The one thing a talk on the phone's own voice asks for: a turn of Clavent itself. */
        const val ASK = "clavent"
        const val TEXT = "text"
        const val OTHERS = "others"
        const val GAP_MS = 300L
        const val MAX_FAILURES = 5
        const val LOST_CHECKS = 3
        const val FALSE_CUT_MS = 2_500L
    }
}
