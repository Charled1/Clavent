package dev.clavent.mcp

import dev.clavent.runtime.LocalMcpUrls
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

/**
 * The status check behind the local (Termux) server dialog: a plain streamable-HTTP MCP handshake
 * (initialize, the initialized notification, tools/list) against a loopback URL, so the user can see
 * the server's reported name/version and its tools — and tell "Termux is not running" apart from a
 * server that answers but is not MCP. Refuses every non-loopback host before connecting: this probe
 * exists only for servers on this phone. The token, when given, goes out as a Bearer header and is
 * never logged; failures carry only a failure kind and an HTTP status.
 */
object LocalMcpProbe {
    enum class Failure { UNREACHABLE, BAD_RESPONSE, HTTP_ERROR, NOT_LOOPBACK }

    sealed interface Outcome {
        data class Ok(
            val serverName: String?,
            val serverVersion: String?,
            val tools: List<String>,
        ) : Outcome

        data class Failed(
            val failure: Failure,
            val httpCode: Int?,
        ) : Outcome
    }

    private const val DEFAULT_TIMEOUT_MS = 3_000
    private const val MAX_TOOLS = 100
    private const val PROTOCOL_VERSION = "2025-03-18"

    private val json = Json { ignoreUnknownKeys = true }

    fun check(
        url: String,
        token: String?,
        timeoutMs: Int = DEFAULT_TIMEOUT_MS,
    ): Outcome {
        val host = runCatching { URI(url).host }.getOrNull()
        if (host == null || !LocalMcpUrls.isLoopbackHost(host)) return Outcome.Failed(Failure.NOT_LOOPBACK, null)
        return try {
            runProtocol(url, token, timeoutMs)
        } catch (_: IOException) {
            Outcome.Failed(Failure.UNREACHABLE, null)
        } catch (_: IllegalArgumentException) {
            Outcome.Failed(Failure.BAD_RESPONSE, null)
        }
    }

    private data class PostResult(
        val code: Int,
        val rpc: JsonObject?,
        val sessionId: String?,
    )

    private fun runProtocol(
        url: String,
        token: String?,
        timeoutMs: Int,
    ): Outcome {
        val init =
            post(
                url,
                token,
                sessionId = null,
                timeoutMs,
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", 1)
                    put("method", "initialize")
                    putJsonObject("params") {
                        put("protocolVersion", PROTOCOL_VERSION)
                        putJsonObject("capabilities") {}
                        putJsonObject("clientInfo") {
                            put("name", "clavent")
                            put("version", "1")
                        }
                    }
                }.toString(),
            )
        post(url, token, init.sessionId, timeoutMs, initializedBody())
        val list =
            post(
                url,
                token,
                init.sessionId,
                timeoutMs,
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", 2)
                    put("method", "tools/list")
                    putJsonObject("params") {}
                }.toString(),
            )
        val info = init.rpc?.get("result")?.jsonObject?.get("serverInfo")?.jsonObject
        return when {
            init.code !in HttpURLConnection.HTTP_OK until HttpURLConnection.HTTP_MULT_CHOICE ->
                Outcome.Failed(Failure.HTTP_ERROR, init.code)
            list.code !in HttpURLConnection.HTTP_OK until HttpURLConnection.HTTP_MULT_CHOICE ->
                Outcome.Failed(Failure.HTTP_ERROR, list.code)
            init.rpc == null || list.rpc == null -> Outcome.Failed(Failure.BAD_RESPONSE, null)
            else ->
                Outcome.Ok(
                    serverName = (info?.get("name") as? JsonPrimitive)?.contentOrNull,
                    serverVersion = (info?.get("version") as? JsonPrimitive)?.contentOrNull,
                    tools = toolNames(list.rpc),
                )
        }
    }

    private fun initializedBody(): String =
        buildJsonObject {
            put("jsonrpc", "2.0")
            put("method", "notifications/initialized")
        }.toString()

    private fun post(
        url: String,
        token: String?,
        sessionId: String?,
        timeoutMs: Int,
        body: String,
    ): PostResult {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.setRequestProperty("Content-Type", "application/json")
        conn.setRequestProperty("Accept", "application/json, text/event-stream")
        token?.takeIf(String::isNotBlank)?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
        sessionId?.let { conn.setRequestProperty("Mcp-Session-Id", it) }
        conn.doOutput = true
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        val code = conn.responseCode
        val ok = code in HttpURLConnection.HTTP_OK until HttpURLConnection.HTTP_MULT_CHOICE
        val stream = if (ok) conn.inputStream else conn.errorStream
        val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        val result = PostResult(code, rpcJson(text), conn.getHeaderField("Mcp-Session-Id"))
        conn.disconnect()
        return result
    }

    /** Plain JSON first; streamable-HTTP servers may answer with an SSE frame (`data: {...}`). */
    private fun rpcJson(text: String): JsonObject? {
        val direct = jsonObjectOrNull(text)
        val fromSse =
            text.lineSequence()
                .lastOrNull { it.startsWith("data:") }
                ?.removePrefix("data:")
                ?.let { jsonObjectOrNull(it) }
        return direct ?: fromSse
    }

    private fun jsonObjectOrNull(text: String): JsonObject? =
        runCatching { json.parseToJsonElement(text.trim()) as? JsonObject }.getOrNull()

    private fun toolNames(rpc: JsonObject): List<String> {
        val tools = rpc["result"]?.jsonObject?.get("tools")?.jsonArray.orEmpty()
        return tools
            .mapNotNull { ((it as? JsonObject)?.get("name") as? JsonPrimitive)?.contentOrNull }
            .take(MAX_TOOLS)
    }
}
