package dev.clavent.live

import dev.clavent.mcp.Effect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A live voice service that says only what a test tells it to. No network, no key. */
class FakeLiveProvider : LiveProvider {
    val starts = mutableListOf<LiveStart>()
    val links = mutableListOf<FakeLink>()

    /** Failures for the coming open() calls, in order; when empty the next open succeeds. */
    val refusals = ArrayDeque<LiveFailure>()
    var keepsConversation = false
    val link get() = links.last()

    override suspend fun open(start: LiveStart): LiveLink {
        starts += start
        refusals.removeFirstOrNull()?.let { throw LiveRefused(it) }
        return FakeLink(resumed = keepsConversation && start.resume != null).also { links += it }
    }
}

class FakeLink(override val resumed: Boolean) : LiveLink {
    override val events = Channel<LiveEvent>(Channel.UNLIMITED)
    val sent = mutableListOf<LiveCommand>()
    var closed = false

    override fun send(command: LiveCommand): Boolean {
        if (closed) return false
        sent += command
        return true
    }

    override fun close() {
        closed = true
        events.close()
    }

    fun say(event: LiveEvent) {
        events.trySend(event)
    }

    fun drop() {
        events.close()
    }

    fun results() = sent.filterIsInstance<LiveCommand.Result>()

    fun notes() = sent.filterIsInstance<LiveCommand.Note>().map { it.text }

    fun asks() = sent.filterIsInstance<LiveCommand.Ask>().map { it.text }

    fun progress() = sent.filterIsInstance<LiveCommand.Progress>()
}

/** Hands whose calls end only when the test says so. */
class FakeHands : LiveHands {
    class Run(val call: LiveCall, val report: (LiveStep) -> Unit) {
        val outcome = CompletableDeferred<LiveOutcome>()
        var cut = false

        fun done(
            text: String = "ok",
            effect: Effect = Effect.CHANGED,
        ) {
            outcome.complete(LiveOutcome(text, effect))
        }
    }

    val runs = mutableListOf<Run>()
    var held = 0
    var renewed = 0
    var ended = 0
    var shown = 0

    override suspend fun run(
        call: LiveCall,
        report: (LiveStep) -> Unit,
    ): LiveOutcome {
        val run = Run(call, report)
        runs += run
        try {
            return run.outcome.await()
        } catch (e: CancellationException) {
            run.cut = true
            throw e
        }
    }

    override fun hold() {
        held++
    }

    override fun release() {
        held--
    }

    override fun renew() {
        renewed++
    }

    override fun end() {
        ended++
    }

    override fun show() {
        shown++
    }
}

class FakePlayer : LivePlayer {
    val played = mutableListOf<String>()
    var cuts = 0
    val said = mutableListOf<String>()

    /** The cut reply can go on. */
    var resumable = false

    override fun play(
        item: String,
        pcm: ByteArray,
    ) {
        played += item
    }

    override fun say(
        item: String,
        text: String,
    ) {
        said += text
    }

    override fun resume() = resumable

    override fun cut(): Long {
        cuts++
        return HEARD_MS
    }

    companion object {
        const val HEARD_MS = 740L
    }
}

fun tool(name: String) = LiveTool(name, "", JsonObject(emptyMap()))

fun call(
    id: String,
    name: String = "screen_do",
    arg: String = "",
) = LiveEvent.Call(LiveCall(id, name, JsonObject(mapOf("q" to JsonPrimitive(arg)))))
