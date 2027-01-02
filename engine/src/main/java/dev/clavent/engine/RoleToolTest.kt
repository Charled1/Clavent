package dev.clavent.engine

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.SocketTimeoutException
import java.net.URL

/** Why a role's "Dene" (try) test failed, in the words the role card shows. */
enum class RoleTestFailure { NO_TOOL_SUPPORT, AUTH, QUOTA, TIMEOUT, NETWORK, HTTP, NO_TOOL_CALL, INVALID_RESPONSE }

/** The outcome of one role tool test; [Failed.detail] is the provider's own short reason, never the key. */
sealed interface RoleTestResult {
    data class Passed(val latencyMs: Long) : RoleTestResult

    data class Failed(
        val kind: RoleTestFailure,
        val code: Int? = null,
        val detail: String? = null,
    ) : RoleTestResult
}

/**
 * ROADMAP 3b-2: one cheap tool call that takes no parameters, through the provider path (the same direct calls
 * the connection test in Model services makes). Passed only when the model actually calls the tool — a plain
 * text answer proves nothing about the tool support every Clavent turn relies on. Keys live only in the headers.
 */
object RoleToolTest {
    const val TOOL_NAME = "clavent_ping"
    private const val ABOUT = "Replies. Takes no arguments."
    private const val TIMEOUT_MS = 45_000
    private const val MAX_RESPONSE_BYTES = 1_048_576
    private const val MAX_ERROR_BYTES = 16_384

    // Thinking models spend tokens before they call a tool; 16 cut them off and read as "no tool call".
    private const val MAX_TOKENS = 4_096
    private const val BUFFER_SIZE = 8_192
    private const val HTTP_SUCCESS_MIN = 200
    private const val HTTP_SUCCESS_MAX = 299
    private const val HTTP_BAD_REQUEST = 400
    private const val HTTP_UNAUTHORIZED = 401
    private const val HTTP_FORBIDDEN = 403
    private const val HTTP_TOO_MANY_REQUESTS = 429
    private val json = Json { ignoreUnknownKeys = true }
    private val quotaWords = listOf("quota", "insufficient", "balance", "billing", "credit")
    private val toolWords = listOf("tool", "function")

    suspend fun test(
        spec: ProviderSpec,
        model: String,
        key: String?,
    ): RoleTestResult = withContext(Dispatchers.IO) { request(spec, model, key) }

    private fun request(
        spec: ProviderSpec,
        model: String,
        key: String?,
    ): RoleTestResult {
        val url = ModelDiscovery.testUrl(spec.baseUrl, spec.api)
        val ready = url != null && !(spec.requiresKey && key.isNullOrBlank())
        return if (!ready) RoleTestResult.Failed(RoleTestFailure.AUTH) else exchange(spec, model, key, url)
    }

    private fun exchange(
        spec: ProviderSpec,
        model: String,
        key: String?,
        url: String,
    ): RoleTestResult {
        val started = System.currentTimeMillis()
        val opened = open(spec, key, url)
        val connection = opened.connection ?: return opened.failure
        return try {
            answer(spec, model, key, connection, started)
        } catch (_: SocketTimeoutException) {
            RoleTestResult.Failed(RoleTestFailure.TIMEOUT)
        } catch (_: Exception) {
            RoleTestResult.Failed(RoleTestFailure.NETWORK)
        } finally {
            connection.disconnect()
        }
    }

    private class Opened(
        val connection: HttpURLConnection?,
        val failure: RoleTestResult.Failed,
    )

    private fun open(
        spec: ProviderSpec,
        key: String?,
        url: String,
    ): Opened =
        try {
            Opened(
                (URL(url).openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    instanceFollowRedirects = false
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                    ModelDiscovery.requestHeaders(spec, key).forEach { (name, value) ->
                        setRequestProperty(name, value)
                    }
                },
                RoleTestResult.Failed(RoleTestFailure.NETWORK),
            )
        } catch (_: SocketTimeoutException) {
            Opened(null, RoleTestResult.Failed(RoleTestFailure.TIMEOUT))
        } catch (_: Exception) {
            Opened(null, RoleTestResult.Failed(RoleTestFailure.NETWORK))
        }

    private fun answer(
        spec: ProviderSpec,
        model: String,
        key: String?,
        connection: HttpURLConnection,
        started: Long,
    ): RoleTestResult {
        connection.outputStream.use { it.write(testBody(spec.api, model).toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        if (code !in HTTP_SUCCESS_MIN..HTTP_SUCCESS_MAX) {
            val errorBody =
                runCatching { connection.errorStream?.use { readBounded(it, MAX_ERROR_BYTES) } }.getOrNull()
            val location = connection.getHeaderField("Location")
            val failed = ModelDiscovery.failure(code, errorBody, location, key)
            val kind = classifyFailure(failed.code, failed.detail, timedOut = false)
            return RoleTestResult.Failed(kind, failed.code, failed.detail)
        }
        val text = readBounded(connection.inputStream)
        val parsed = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        return when {
            parsed == null -> RoleTestResult.Failed(RoleTestFailure.INVALID_RESPONSE)
            hasToolCall(spec.api, text) -> RoleTestResult.Passed(System.currentTimeMillis() - started)
            else -> RoleTestResult.Failed(RoleTestFailure.NO_TOOL_CALL)
        }
    }

    /** The HTTP failure kinds, from the status and the provider's cleaned reason. Timeout wins over everything. */
    fun classifyFailure(
        code: Int?,
        detail: String?,
        timedOut: Boolean,
    ): RoleTestFailure {
        val reason = detail?.lowercase().orEmpty()
        return when {
            timedOut -> RoleTestFailure.TIMEOUT
            code == HTTP_UNAUTHORIZED || code == HTTP_FORBIDDEN -> RoleTestFailure.AUTH
            code == HTTP_TOO_MANY_REQUESTS || quotaWords.any { it in reason } -> RoleTestFailure.QUOTA
            code == HTTP_BAD_REQUEST && toolWords.any { it in reason } -> RoleTestFailure.NO_TOOL_SUPPORT
            code == null -> RoleTestFailure.NETWORK
            else -> RoleTestFailure.HTTP
        }
    }

    /** Whether a 2xx answer actually carries a tool call, in the shape of its API format. */
    fun hasToolCall(
        api: String,
        text: String,
    ): Boolean {
        val root = runCatching { json.parseToJsonElement(text) as? JsonObject }.getOrNull() ?: return false

        fun JsonObject.typeIs(kind: String): Boolean = (this["type"] as? JsonPrimitive)?.contentOrNull == kind

        return when (api) {
            ProviderSpec.API_ANTHROPIC ->
                (root["content"] as? JsonArray)?.filterIsInstance<JsonObject>()
                    ?.any { it.typeIs("tool_use") } == true
            ProviderSpec.API_RESPONSES ->
                (root["output"] as? JsonArray)?.filterIsInstance<JsonObject>()
                    ?.any { it.typeIs("function_call") } == true
            else -> {
                val message =
                    ((root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject)?.get("message") as? JsonObject
                (message?.get("tool_calls") as? JsonArray)?.isNotEmpty() == true
            }
        }
    }

    /** One trivial tool call, no parameters, in the shape of its API format (the model must call it). */
    fun testBody(
        api: String,
        model: String,
    ): String {
        val prompt = "Call the $TOOL_NAME tool with no arguments."
        val emptySchema =
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {}
            }
        val gemini = "gemini" in model.lowercase()
        // Gemini's service has refused an object without fields; no field at all says the same.
        val tool = toolJson(api, emptySchema.takeUnless { gemini })
        val body =
            buildJsonObject {
                put("model", model)
                when (api) {
                    ProviderSpec.API_RESPONSES -> {
                        put("max_output_tokens", MAX_TOKENS)
                        put("input", prompt)
                    }
                    else -> {
                        put("max_tokens", MAX_TOKENS)
                        putJsonArray("messages") {
                            addJsonObject {
                                put("role", "user")
                                put("content", prompt)
                            }
                        }
                        if (api == ProviderSpec.API_CHAT) {
                            put("tool_choice", "auto")
                            if (gemini) put("reasoning_effort", "low")
                        }
                    }
                }
                put("tools", tool)
            }
        return json.encodeToString(JsonObject.serializer(), body)
    }

    private fun toolJson(
        api: String,
        emptySchema: JsonObject?,
    ): JsonArray =
        buildJsonObject {
            // Beside the name in every format: Google refuses the whole request over a field one level too high.
            when (api) {
                ProviderSpec.API_ANTHROPIC -> {
                    put("name", TOOL_NAME)
                    put("description", ABOUT)
                    emptySchema?.let { put("input_schema", it) }
                }
                ProviderSpec.API_RESPONSES -> {
                    put("type", "function")
                    put("name", TOOL_NAME)
                    put("description", ABOUT)
                    emptySchema?.let { put("parameters", it) }
                }
                else -> {
                    put("type", "function")
                    putJsonObject("function") {
                        put("name", TOOL_NAME)
                        put("description", ABOUT)
                        emptySchema?.let { put("parameters", it) }
                    }
                }
            }
        }.let { obj -> JsonArray(listOf(obj)) }

    private fun readBounded(
        input: InputStream,
        limit: Int = MAX_RESPONSE_BYTES,
    ): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(BUFFER_SIZE)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            if (out.size() + read > limit) error("provider response too large")
            out.write(buffer, 0, read)
        }
        return out.toString(Charsets.UTF_8.name())
    }
}
