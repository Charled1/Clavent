// Adapted from dsh-android: app/src/main/java/io/github/jackwener/dsh/core/engine/JsonRpcPeer.kt
// DSH_REF 283a6eafeba171f744951c0d4f3182e47f8f197f
// Licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
package dev.clavent.engine

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class JsonRpcException(val code: Int, message: String, val data: JsonElement? = null) : Exception(message)

/**
 * Newline-delimited JSON-RPC 2.0 over a byte-stream pair (the dsh SDK channel, ENGINE-CONTRACT section 2).
 * Notifications reach [notifications] one at a time in wire order; incoming requests run concurrently
 * and are always answered (an unhandled method gets a method-not-found error, never silence).
 */
class JsonRpcPeer(
    private val input: InputStream,
    private val output: OutputStream,
    private val scope: CoroutineScope,
    /** Bounds every [request] wait (G1/O-3): an engine that never answers must not hang a caller forever. */
    private val requestTimeoutMs: Long = DEFAULT_REQUEST_TIMEOUT_MS,
) {
    private val nextId = AtomicLong(1)
    private val pending = ConcurrentHashMap<Long, CompletableDeferred<JsonElement>>()
    private val writeLock = Mutex()
    private val flow = MutableSharedFlow<Pair<String, JsonObject>>(extraBufferCapacity = 4096)

    // Reader -> this queue -> [flow]: the reader never suspends on a slow collector (G1/O-3). UNLIMITED
    // makes trySend non-blocking; the single forwarder is the only emitter, so wire order is preserved.
    private val notificationQueue = Channel<Pair<String, JsonObject>>(Channel.UNLIMITED)
    private val readJob: Job
    private val outbox = Channel<JsonObject>(Channel.UNLIMITED)

    /** Parent of the running request handlers: cancelled when the channel ends, so nothing waits on a dead engine. */
    private val handlers = SupervisorJob(scope.coroutineContext[Job])

    @Volatile private var closed = false

    val notifications: SharedFlow<Pair<String, JsonObject>> = flow.asSharedFlow()

    /** True once the channel ended (EOF, I/O error or [close]). */
    val isClosed: Boolean get() = closed

    /** Number of active [notifications] collectors (late collectors miss earlier events). */
    val notificationSubscribers: StateFlow<Int> get() = flow.subscriptionCount

    /** Handler for requests the engine sends us. Throw [JsonRpcException] to answer with an error. */
    @Volatile
    var onRequest: suspend (method: String, params: JsonObject) -> JsonElement = { method, _ ->
        throw JsonRpcException(METHOD_NOT_FOUND, "method not found: $method")
    }

    init {
        require(requestTimeoutMs > 0) { "requestTimeoutMs must be positive: $requestTimeoutMs" }
        scope.launch {
            for ((method, params) in notificationQueue) {
                flow.emit(method to params)
                if (method == CLOSED_METHOD) break
            }
        }
        scope.launch {
            for (msg in outbox) {
                try {
                    send(msg)
                } catch (_: IOException) {
                    // channel closed: nobody to tell
                }
            }
        }
        readJob =
            scope.launch(Dispatchers.IO) {
                try {
                    input.bufferedReader().useLines { lines ->
                        for (line in lines) if (line.isNotBlank()) dispatch(line)
                    }
                } catch (_: IOException) {
                    // channel closed
                } finally {
                    failPending()
                    // Last item of the stream, after every notification read before EOF (same queue, so in order);
                    // queued even when this reader was cancelled by close(): trySend never suspends.
                    withContext(NonCancellable) { notificationQueue.trySend(CLOSED_METHOD to JsonObject(emptyMap())) }
                }
            }
    }

    suspend fun request(
        method: String,
        params: JsonObject,
    ): JsonElement {
        if (closed) throw JsonRpcException(CLOSED, "channel closed")
        val id = nextId.getAndIncrement()
        val deferred = CompletableDeferred<JsonElement>()
        pending[id] = deferred
        try {
            // Re-check after registering: a reader EOF between the first check and the put would never complete us.
            if (closed) throw JsonRpcException(CLOSED, "channel closed")
            return withTimeout(requestTimeoutMs) {
                send(
                    buildJsonObject {
                        put("jsonrpc", "2.0")
                        put("id", id)
                        put("method", method)
                        put("params", params)
                    },
                )
                deferred.await()
            }
        } catch (e: TimeoutCancellationException) {
            throw JsonRpcException(TIMEOUT, "request timed out after $requestTimeoutMs ms: $method")
        } catch (e: IOException) {
            throw JsonRpcException(CLOSED, "channel closed: ${e.message}")
        } finally {
            pending.remove(id)
        }
    }

    fun notify(
        method: String,
        params: JsonObject,
    ) {
        outbox.trySend(
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", method)
                put("params", params)
            },
        )
    }

    fun close() {
        outbox.close()
        runCatching { input.close() }
        runCatching { output.close() }
        readJob.cancel()
        failPending()
    }

    private fun failPending() {
        closed = true
        // An open approval card for a dead engine is withdrawn: its handler is cancelled, nobody gets an answer.
        handlers.cancel()
        pending.values.forEach { it.completeExceptionally(JsonRpcException(CLOSED, "channel closed")) }
        pending.clear()
    }

    private suspend fun send(msg: JsonObject) =
        writeLock.withLock {
            val bytes = (msg.toString() + "\n").toByteArray()
            withContext(Dispatchers.IO) {
                output.write(bytes)
                output.flush()
            }
        }

    private fun dispatch(line: String) {
        val msg = runCatching { Json.parseToJsonElement(line).jsonObject }.getOrNull() ?: return
        val id = msg["id"]
        val method = msg["method"]?.jsonPrimitive?.contentOrNull
        val params = (msg["params"] as? JsonObject) ?: JsonObject(emptyMap())
        when {
            method != null && id != null && id !is JsonNull -> scope.launch(handlers) { answer(id, method, params) }
            // Never suspends the reader (G1/O-3): a full [flow] buffer used to stall this loop,
            // so a pending response behind the notifications was never read.
            method != null -> notificationQueue.trySend(method to params)
            id != null -> {
                val key = (id as? JsonPrimitive)?.longOrNull ?: return
                val deferred = pending.remove(key) ?: return
                val err = msg["error"] as? JsonObject
                if (err != null) {
                    deferred.completeExceptionally(
                        JsonRpcException(
                            err["code"]?.jsonPrimitive?.longOrNull?.toInt() ?: -1,
                            err["message"]?.jsonPrimitive?.contentOrNull ?: "error",
                            err["data"],
                        ),
                    )
                } else {
                    deferred.complete(msg["result"] ?: JsonNull)
                }
            }
        }
    }

    private suspend fun answer(
        id: JsonElement,
        method: String,
        params: JsonObject,
    ) {
        val response =
            try {
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("result", onRequest(method, params))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: JsonRpcException) {
                errorFrame(id, e.code, e.message ?: "error")
            } catch (e: Throwable) {
                errorFrame(id, INTERNAL, e.message ?: e.javaClass.simpleName)
            }
        try {
            send(response)
        } catch (_: IOException) {
            // channel closed
        }
    }

    private fun errorFrame(
        id: JsonElement,
        code: Int,
        message: String,
    ) = buildJsonObject {
        put("jsonrpc", "2.0")
        put("id", id)
        put(
            "error",
            buildJsonObject {
                put("code", code)
                put("message", message)
            },
        )
    }

    companion object {
        const val METHOD_NOT_FOUND = -32601
        const val INTERNAL = -32603
        const val CLOSED = -32000

        /** [JsonRpcException.code] when a [request] got no answer within its timeout (G1/O-3). */
        const val TIMEOUT = -32001

        /**
         * Default bound for one [request]'s answer wait. Longer than EngineConnection's 90 s
         * initialize timeout, so an outer deadline still fires first where one exists.
         */
        const val DEFAULT_REQUEST_TIMEOUT_MS = 120_000L

        /** Synthetic notification emitted once, as the last item of [notifications], when the channel ends. */
        const val CLOSED_METHOD = "\$/closed"
    }
}
