package dev.clavent.live

import dev.clavent.mcp.Effect
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.serialization.json.JsonObject

/** Where the session is. Voice and hands have their own state, because they run at the same time (ADR-0105). */
enum class LivePhase { IDLE, CONNECTING, LIVE, RECONNECTING, PAUSED, CLOSING, ENDED }

enum class LiveVoice { QUIET, LISTENING, SPEAKING }

enum class LiveHandsState { FREE, WORKING, NEEDS_YOU, USER_HAS_IT }

/** Why the paid link is closed for a while. Only the user goes on from here. */
enum class LivePause { CALL, LOCKED, AUDIO_ROUTE, QUIET }

enum class LiveEnd { USER, GOODBYE, IDLE, TIME, COST, NETWORK, AUTH, QUOTA, PROVIDER, STOPPED }

enum class LiveFailure(val retry: Boolean) {
    NETWORK(true),
    BUSY(true),
    AUTH(false),
    QUOTA(false),
    REJECTED(false),
}

class LiveRefused(val failure: LiveFailure) : Exception(failure.name)

/** What the live model may ask for: the name, description and schema of a phone tool. */
data class LiveTool(val name: String, val description: String, val schema: JsonObject)

data class LiveCall(val id: String, val tool: String, val args: JsonObject)

/** [resume] is the service's own handle; [recap] is for a service that no longer knows the conversation. */
data class LiveStart(
    val instructions: String,
    val tools: List<LiveTool>,
    val resume: String?,
    val recap: String?,
)

/** Totals since the link opened, not differences. A service that reports differences is added up in its adapter. */
data class LiveUsage(
    val seconds: Long = 0,
    val textIn: Long = 0,
    val audioIn: Long = 0,
    val cachedIn: Long = 0,
    val textOut: Long = 0,
    val audioOut: Long = 0,
)

sealed interface LiveEvent {
    /** The user began to speak, as the service heard it. */
    data object UserSpeaking : LiveEvent

    data class UserSaid(val text: String, val final: Boolean) : LiveEvent

    /** [item] names the reply the sound belongs to, so a cut reply that arrives late can be dropped. */
    class Audio(val item: String, val pcm: ByteArray) : LiveEvent

    data class Saying(val item: String, val text: String) : LiveEvent

    /** A sentence to be spoken by the phone: a service without a voice of its own sends these instead of [Audio]. */
    data class Speech(val item: String, val text: String) : LiveEvent

    /** What cut the reply was no speech (a cough, a door): the reply may go on. */
    data object FalseStart : LiveEvent

    data object Interrupted : LiveEvent

    data object TurnDone : LiveEvent

    data class Call(val call: LiveCall) : LiveEvent

    data class CallCancelled(val id: String) : LiveEvent

    data class ResumeToken(val token: String) : LiveEvent

    /** The service will close this link in [leftMs]. */
    data class EndingSoon(val leftMs: Long) : LiveEvent

    data class Usage(val total: LiveUsage) : LiveEvent

    data class Failed(val failure: LiveFailure) : LiveEvent
}

sealed interface LiveCommand {
    class Mic(val pcm: ByteArray) : LiveCommand

    /** The user cut [item] after hearing [heardMs] of it; the service forgets the rest. */
    data class Cut(val item: String, val heardMs: Long) : LiveCommand

    data class Result(val callId: String, val text: String, val effect: Effect) : LiveCommand

    /** The call still runs. [aloud]: worth saying now; otherwise only something the model may use later. */
    data class Progress(val callId: String, val text: String, val aloud: Boolean) : LiveCommand

    /** What the user asked for, once the session has taken out the orders it obeys itself ([LiveWords]). */
    data class Ask(val text: String) : LiveCommand

    /** A sentence of the answer to a call that still runs, worth saying now. */
    data class Line(val callId: String, val text: String) : LiveCommand

    /** A fact for the model that asks for no reply. */
    data class Note(val text: String) : LiveCommand
}

/** A live voice service. Its adapter turns its wire format into [LiveEvent]s and [LiveCommand]s, no more. */
interface LiveProvider {
    /** Opens a link or throws [LiveRefused]. */
    suspend fun open(start: LiveStart): LiveLink
}

interface LiveLink {
    /** Closes when the link is gone. */
    val events: ReceiveChannel<LiveEvent>

    /** True when the service still has the conversation of [LiveStart.resume]. */
    val resumed: Boolean

    /** Never waits; false when the link is gone. */
    fun send(command: LiveCommand): Boolean

    fun close()
}

sealed interface LiveStep {
    data class Doing(val label: String) : LiveStep

    /** What the whole call is about, for the summary. */
    data class About(val title: String) : LiveStep

    data class Line(val text: String) : LiveStep

    data object NeedsYou : LiveStep

    data object Answered : LiveStep
}

data class LiveOutcome(val text: String, val effect: Effect)

/** The phone side. Every call goes through the same policy, approvals and audit as a chat's call. */
interface LiveHands {
    suspend fun run(
        call: LiveCall,
        report: (LiveStep) -> Unit,
    ): LiveOutcome

    /** The user took the phone: no agent of this app may act until [release]. */
    fun hold()

    fun release()

    /** Work was stopped: cards and permissions given for it no longer count. */
    fun renew()

    fun end()

    /** The user wants to see the work: from now on it happens on their own screen. */
    fun show() = Unit
}

/** The loudspeaker. It calls [LiveSession.playerQuiet] when everything it was given has been heard. */
interface LivePlayer {
    fun play(
        item: String,
        pcm: ByteArray,
    )

    /** Speaks [text] with the phone's own voice, after what is already waiting. */
    fun say(
        item: String,
        text: String,
    ) = Unit

    /** Silences at once and returns how much of the current item was heard. */
    fun cut(): Long

    /** Goes on with what [cut] silenced; false when nothing is left of it. */
    fun resume(): Boolean = false
}

/** [costMicros] is in millionths of a dollar. Zero or less means no cap on cost. */
data class LiveLimits(
    val maxMs: Long = 600_000,
    val maxCostMicros: Long = 0,
    val quietMs: Long = 90_000,
    val pausedMs: Long = 600_000,
    val openMs: Long = 15_000,
    val reconnectMs: Long = 45_000,
    val closeMs: Long = 60_000,
    val progressMs: Long = 4_000,
    val callsPerRequest: Int = 40,
    val maxWaiting: Int = 8,
    val resultChars: Int = 6_000,
)

/** Millionths of a dollar per minute, and per million tokens. All zero: the price is unknown. */
data class LiveRates(
    val perMinute: Long = 0,
    val textIn: Long = 0,
    val audioIn: Long = 0,
    val cachedIn: Long = 0,
    val textOut: Long = 0,
    val audioOut: Long = 0,
)

data class LiveSetup(
    val instructions: String,
    val tools: List<LiveTool>,
    val limits: LiveLimits = LiveLimits(),
    val rates: LiveRates = LiveRates(),
)

class LiveParts(val provider: LiveProvider, val hands: LiveHands, val player: LivePlayer)

data class LiveJob(val tool: String, val label: String, val startedAt: Long)

/** One finished call for the summary: what was done and how it ended, never what was on the screen. */
data class LiveDone(val tool: String, val label: String, val effect: Effect)

data class LiveSummary(val why: LiveEnd, val activeMs: Long, val costMicros: Long?, val done: List<LiveDone>, val tape: List<LiveSpan> = emptyList())

/** Everything a screen needs. [heard] and [said] are speech: shown, never logged. */
data class LiveView(
    val phase: LivePhase = LivePhase.IDLE,
    val voice: LiveVoice = LiveVoice.QUIET,
    val hands: LiveHandsState = LiveHandsState.FREE,
    val paused: LivePause? = null,
    val job: LiveJob? = null,
    val waiting: Int = 0,
    val heard: String = "",
    val said: String = "",
    val muted: Boolean = false,
    val activeMs: Long = 0,
    /** Null when the price is not known. */
    val costMicros: Long? = null,
    val nearLimit: Boolean = false,
    val summary: LiveSummary? = null,
    /** The last stretch of the talk; [at] is the session's clock when this view was made. */
    val tape: List<LiveSpan> = emptyList(),
    val at: Long = 0,
)
