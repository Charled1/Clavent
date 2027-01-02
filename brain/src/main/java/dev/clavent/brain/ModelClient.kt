package dev.clavent.brain

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

/** Where a step goes. [key] never reaches a record, a message or an error. */
data class ModelPlace(
    val api: String,
    val baseUrl: String,
    val key: String?,
    val headers: Map<String, String> = emptyMap(),
)

/** Sends one step to a model service and reads its answer as it is written. Android's own TLS carries it. */
class ModelClient(
    private val pause: suspend (Long) -> Unit = { delay(it) },
    private val open: (String) -> HttpURLConnection = { at -> URL(at).let { if (LanConnection.fits(it)) LanConnection(it) else it.openConnection() as HttpURLConnection } },
) {
    /** Models that know no choice of how long to think. */
    private val plain: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** A busy service is asked again a few times; an answer that has begun is never asked for twice. */
    suspend fun step(
        place: ModelPlace,
        ask: StepAsk,
        messages: JsonArray,
        /** Before each new try: which one it is and of how many. */
        onWait: (Int, Int) -> Unit = { _, _ -> },
        onText: (String) -> Unit = {},
    ): BrainSays {
        var tries = 0
        val who = "${place.baseUrl} ${ask.model}"
        var asked = if (who in plain) ask.copy(effort = null) else ask
        while (true) {
            var begun = false
            try {
                return once(place, asked, messages) {
                    begun = true
                    onText(it)
                }
            } catch (e: ModelFailed) {
                val aboutEffort = e.status == BAD_REQUEST && EFFORT.containsMatchIn(e.message.orEmpty())
                if (!begun && asked.effort != null && aboutEffort) {
                    // This model does not know the word; it thinks as it usually does.
                    plain += who
                    asked = asked.copy(effort = null)
                    continue
                }
                if (begun || !e.passing() || ++tries >= TRIES) throw e
                onWait(tries + 1, TRIES)
                pause((e.retryAfterMs ?: (FIRST_WAIT_MS shl tries)).coerceAtMost(LONGEST_WAIT_MS))
            }
        }
    }

    private fun ModelFailed.passing() = status == NO_ANSWER || status == TOO_MANY || status == REQUEST_TIMEOUT || status >= SERVER

    private suspend fun once(
        place: ModelPlace,
        ask: StepAsk,
        messages: JsonArray,
        onText: (String) -> Unit,
    ): BrainSays {
        // Beside the caller, not inside: a stop must not wait until a blocked read hears that its line was closed.
        val work = CoroutineScope(Dispatchers.IO).async { talk(place, ask, messages, onText) }
        return try {
            work.await()
        } finally {
            work.cancel()
        }
    }

    private suspend fun talk(
        place: ModelPlace,
        ask: StepAsk,
        messages: JsonArray,
        onText: (String) -> Unit,
    ): BrainSays =
        coroutineScope {
            val wire = ModelWire.of(place.api)
            val conn =
                open(place.baseUrl.trimEnd('/') + wire.path).apply {
                    requestMethod = "POST"
                    connectTimeout = CONNECT_MS
                    readTimeout = SILENCE_MS
                    doOutput = true
                    // A key must not travel on to wherever a redirect points.
                    instanceFollowRedirects = false
                    setRequestProperty("Content-Type", "application/json")
                    setRequestProperty("Accept", "text/event-stream")
                    (wire.headers(place.key) + place.headers).forEach { (k, v) -> setRequestProperty(k, v) }
                }
            // A blocked read does not hear a cancelled coroutine; closing the line ends it.
            val stop =
                launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        awaitCancellation()
                    } finally {
                        conn.disconnect()
                    }
                }
            try {
                conn.outputStream.use { it.write(wire.body(ask, messages).toString().toByteArray()) }
                val status = conn.responseCode
                if (status != HttpURLConnection.HTTP_OK) throw failure(conn, status)
                val reader = wire.reader(ask.tools)
                conn.inputStream.bufferedReader().useLines { lines ->
                    lines.filter { it.startsWith(DATA) }.map { it.removePrefix(DATA).trim() }.filter { it.isNotEmpty() && it != "[DONE]" }.forEach { data ->
                        coroutineContext.ensureActive()
                        (Json.parseToJsonElement(data) as? JsonObject)?.let(reader::take)?.let(onText)
                    }
                }
                reader.says()
            } catch (e: IOException) {
                coroutineContext.ensureActive()
                throw ModelFailed("no connection to the model service", NO_ANSWER).apply { initCause(e) }
            } finally {
                stop.cancel()
            }
        }

    private fun failure(
        conn: HttpURLConnection,
        status: Int,
    ): ModelFailed {
        val body = runCatching { conn.errorStream?.bufferedReader()?.use { it.readText().take(MAX_ERROR) } }.getOrNull().orEmpty()
        val said =
            runCatching {
                Json.parseToJsonElement(body).let { if (it is JsonArray) it.firstOrNull() else it }.let { it as? JsonObject }?.let { it.obj("error")?.str("message") ?: it.str("message") }
            }.getOrNull()
        val wait = conn.getHeaderField("retry-after")?.toLongOrNull()?.times(MILLIS)
        // The service's words alone may not say what kind of failure it was; the number does.
        val numbered = status >= SERVER || status in NUMBERED
        return ModelFailed(
            if (said == null) {
                "HTTP $status"
            } else if (numbered) {
                "$said (HTTP $status)"
            } else {
                said
            },
            status,
            wait,
        )
    }

    private companion object {
        const val DATA = "data:"
        const val TRIES = 4
        const val FIRST_WAIT_MS = 1_000L
        const val LONGEST_WAIT_MS = 60_000L
        const val CONNECT_MS = 20_000

        /** Thinking models may be silent for long; services send a sign of life in between. */
        const val SILENCE_MS = 180_000
        const val NO_ANSWER = -1
        const val BAD_REQUEST = 400
        val EFFORT = Regex("effort|reasoning|thinking|output_config", RegexOption.IGNORE_CASE)
        const val REQUEST_TIMEOUT = 408
        const val TOO_MANY = 429
        const val SERVER = 500
        val NUMBERED = setOf(401, 402, 403, REQUEST_TIMEOUT, TOO_MANY)
        const val MAX_ERROR = 20_000
        const val MILLIS = 1_000L
    }
}
