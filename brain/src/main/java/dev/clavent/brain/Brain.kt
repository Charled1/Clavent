package dev.clavent.brain

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.concurrent.thread

/** One thing the model wants done. [write] false only where the tool surely changes nothing; [resource] is what two calls may not touch at once. */
data class BrainCall(
    val id: String,
    val tool: String,
    val arguments: JsonObject,
    val write: Boolean,
    val resource: String = "",
)

/** Client id stays the same from the pending chat row to the saved user event. */
data class BrainSteer(val id: String, val text: String)

/** The model's answer to one step. */
data class BrainSays(
    val text: String,
    val calls: List<BrainCall> = emptyList(),
    val inputTokens: Long = 0,
    val outputTokens: Long = 0,
    /** The service's own form of the answer; it comes back unchanged in the next step's messages. */
    val raw: JsonObject? = null,
    val steer: BrainSteer? = null,
    val costUsd: Double? = null,
)

/** What a tool did: [effect] is the tool contract's own word (NO_CHANGE, CHANGED, UNKNOWN, FAILED). */
data class BrainDid(
    val effect: String,
    val output: String,
    /** What the tool showed; the model sees it with its next step, the brain's record keeps only the words. */
    val picture: SentPicture? = null,
)

/** The model behind the brain. [messages] are the brain's neutral messages; [summary] asks for a short account of them instead of a step. */
fun interface BrainModel {
    suspend fun step(
        session: String,
        turn: String,
        messages: JsonArray,
        summary: Boolean,
    ): BrainSays
}

/** The hands of the brain. Whoever implements it checks every call again: the brain's word is never a permission. */
fun interface BrainTools {
    suspend fun run(
        session: String,
        turn: String,
        call: BrainCall,
    ): BrainDid
}

/** A line of a session's record. */
data class BrainEvent(
    val session: String,
    val seq: Long,
    val type: String,
    val turn: String?,
    val data: JsonObject,
)

class BrainRefused(
    val kind: String,
) : Exception(kind)

/**
 * The thin shell round the Blood brain: it carries its questions to the model and the tools and their answers back. It
 * keeps no state of a conversation; when the brain breaks, a new one reads the record and goes on ([restarts]).
 */
class Brain(
    private val scope: CoroutineScope,
    private val model: BrainModel,
    private val tools: BrainTools,
    private val core: ((String) -> Unit) -> BrainCore,
) {
    private val ids = AtomicLong()
    private val asked = ConcurrentHashMap<String, CompletableDeferred<JsonObject>>()
    private val models = ConcurrentHashMap<String, Job>()

    private data class CallKey(val session: String, val turn: String, val call: String)

    private val calls = ConcurrentHashMap<CallKey, Job>()
    private val lastSeen = ConcurrentHashMap<String, Long>()
    private val stream = MutableSharedFlow<BrainEvent>(replay = 0, extraBufferCapacity = 1024)

    /** Every new line of every session's record, in order. */
    val events: SharedFlow<BrainEvent> = stream

    @Volatile private var running: BrainCore? = null

    @Volatile private var closed = false

    @Volatile var restarts = 0
        private set

    /** Starts the brain and waits until it has read its records. */
    suspend fun start() {
        boot()
        greet()
    }

    private suspend fun greet() {
        val sessions = ask("engine/hello") { put("protocol", "1.0") }["openSessions"]?.jsonArray.orEmpty()
        sessions.map { it.jsonObject }.forEach { s ->
            val session = s.getValue("sessionId").jsonPrimitive.content
            // After a break the lines this side has not seen yet come first; on a cold start the record itself is the history.
            subscribe(session, lastSeen[session] ?: s["lastSeq"]?.jsonPrimitive?.longOrNull ?: 0)
        }
    }

    private fun boot() {
        val c = core(::onLine)
        running = c
        // A thread of its own: the native loop never gives it back, and no coroutine may hang on that.
        thread(name = "clavent-brain", isDaemon = true) {
            val ran = runCatching { c.run() }
            if (!closed && running === c) onBroken(ran.getOrDefault(BROKEN), ran.exceptionOrNull())
        }
    }

    private fun onBroken(
        code: Int,
        cause: Throwable?,
    ) {
        val error = BrainRefused("BROKEN_$code")
        error.initCause(cause)
        asked.values.toList().forEach { it.completeExceptionally(error) }
        asked.clear()
        (models.values + calls.values).forEach { it.cancel() }
        models.clear()
        calls.clear()
        if (restarts >= MAX_RESTARTS) return
        restarts++
        boot()
        scope.launch { runCatching { greet() } }
    }

    fun close() {
        closed = true
        running?.close()
    }

    suspend fun create(
        session: String,
        helper: Boolean = false,
    ) {
        require(BrainNative.SAFE.matches(session)) { "bad session name" }
        ask("session/create") {
            put("sessionId", session)
            put("helper", helper)
        }
        subscribe(session, 0)
    }

    private suspend fun subscribe(
        session: String,
        after: Long,
    ) {
        ask("session/subscribe") {
            put("sessionId", session)
            put("afterSeq", after)
        }
    }

    /** Starts a turn and gives its id; the same [message] id never starts a second one. */
    suspend fun say(
        session: String,
        message: String,
        text: String,
    ): String =
        ask("turn/start") {
            put("sessionId", session)
            put("clientMessageId", message)
            put("input", text)
        }.getValue("turnId").jsonPrimitive.content

    suspend fun cancel(
        session: String,
        turn: String,
    ) {
        ask("turn/cancel") {
            put("sessionId", session)
            put("turnId", turn)
        }
    }

    /** Hepsini durdur: every turn of every session ends now. */
    suspend fun stopAll() {
        ask("engine/stopAll") {}
    }

    private suspend fun ask(
        method: String,
        params: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
    ): JsonObject {
        val id = ids.incrementAndGet().toString()
        val answer = CompletableDeferred<JsonObject>()
        asked[id] = answer
        feed(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("id", id)
                put("method", method)
                putJsonObject("params", params)
            },
        )
        return try {
            withTimeout(ANSWER_MS) { answer.await() }
        } finally {
            asked.remove(id)
        }
    }

    private fun feed(line: JsonObject) {
        running?.feed(line.toString())
    }

    /** On the brain's thread: nothing here may wait. */
    private fun onLine(line: String) {
        val m = Json.parseToJsonElement(line).jsonObject
        val id = (m["id"] as? JsonPrimitive)?.contentOrNull
        val params = m["params"] as? JsonObject ?: JsonObject(emptyMap())
        when (m["method"]?.jsonPrimitive?.content) {
            null -> answered(id ?: return, m)
            "session/event" ->
                event(params).let {
                    // The legacy tool/cancel contains only a provider-local id. Its immediately
                    // following call/ended event also identifies the owning session and turn.
                    if (it.type == "call/ended" && it.turn != null) {
                        calls.remove(CallKey(it.session, it.turn, it.data.text("callId")))?.cancel()
                    }
                    lastSeen[it.session] = it.seq
                    stream.tryEmit(it)
                }
            "model/request" -> askModel(id ?: return, params)
            "model/cancel" -> models.remove(params.text("requestId"))?.cancel()
            "tool/execute" -> runTool(id ?: return, params)
            "tool/cancel" -> Unit // handled by the scoped call/ended event
        }
    }

    private fun answered(
        id: String,
        m: JsonObject,
    ) {
        val waiting = asked.remove(id) ?: return
        val error = m["error"] as? JsonObject
        if (error == null) waiting.complete(m.getValue("result").jsonObject) else waiting.completeExceptionally(BrainRefused(error.text("message")))
    }

    private fun event(p: JsonObject): BrainEvent {
        val e = p.getValue("event").jsonObject
        return BrainEvent(
            p.text("sessionId"),
            e["seq"]?.jsonPrimitive?.longOrNull ?: 0,
            e.text("type"),
            (e["turnId"] as? JsonPrimitive)?.contentOrNull,
            e["data"] as? JsonObject ?: JsonObject(emptyMap()),
        )
    }

    private fun askModel(
        id: String,
        p: JsonObject,
    ) = answer(id, id, models) {
        val says = model.step(p.text("sessionId"), p.text("turnId"), p["messages"]?.jsonArray ?: JsonArray(emptyList()), p.text("purpose") == "summary")
        buildJsonObject {
            put("text", says.text)
            putJsonArray("calls") { says.calls.forEach { add(it.json()) } }
            says.raw?.let { put("raw", it) }
            says.steer?.let {
                putJsonObject("steer") {
                    put("clientMessageId", it.id)
                    put("input", it.text)
                }
            }
            putJsonObject("usage") {
                put("input", says.inputTokens)
                put("output", says.outputTokens)
            }
        }
    }

    private fun runTool(
        id: String,
        p: JsonObject,
    ) = answer(id, CallKey(p.text("sessionId"), p.text("turnId"), p.text("callId")), calls) {
        val call = BrainCall(p.text("callId"), p.text("tool"), p["arguments"] as? JsonObject ?: JsonObject(emptyMap()), write = true)
        val did = tools.run(p.text("sessionId"), p.text("turnId"), call)
        buildJsonObject {
            put("effect", did.effect)
            put("output", did.output)
        }
    }

    /** Does [work] beside the brain and sends its result, or why there is none, as the answer to [id]. */
    private fun <K : Any> answer(
        id: String,
        key: K,
        jobs: ConcurrentHashMap<K, Job>,
        work: suspend () -> JsonObject,
    ) {
        val from = running
        val job =
            scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                val (field, value) =
                    try {
                        "result" to work()
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        "error" to buildJsonObject { put("message", e.message ?: e.javaClass.simpleName) }
                    }
                val line =
                    buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", id)
                        put(field, value)
                    }
                // An answer to a brain that is gone means nothing to the one after it.
                if (running === from) from?.feed(line.toString())
            }
        jobs[key] = job
        job.invokeOnCompletion { jobs.remove(key, job) }
        job.start()
    }

    private companion object {
        const val ANSWER_MS = 15_000L
        const val BROKEN = -1
        const val MAX_RESTARTS = 3
    }
}

private fun BrainCall.json() =
    buildJsonObject {
        put("callId", id)
        put("tool", tool)
        put("class", if (write) "write" else "read")
        put("resource", resource)
        put("arguments", arguments)
    }

private fun JsonObject.text(name: String): String = (get(name) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull.orEmpty()
