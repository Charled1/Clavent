package dev.clavent.engine

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ImageContent
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.RemoteMcpServer
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.policy.ApprovalAnswer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * The tools of the servers the user added (streamable HTTP, also a server in Termux on this phone), under
 * `mcp__<server>__<tool>`. What they say about themselves approves nothing: every call passes [judge] like any other.
 */
class RemoteTools(
    private val scope: CoroutineScope,
    /** The servers that are switched on, with the key each is reached with. */
    private val servers: () -> List<Pair<RemoteMcpServer, String?>>,
    private val judge: suspend (ApprovalRequest) -> ApprovalAnswer,
    private val writes: WriteGuard,
    private val log: (String) -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
    private val open: (String) -> HttpURLConnection = { URL(it).openConnection() as HttpURLConnection },
) {
    /** One server as it was last seen; another address or key makes a new one. */
    private class Seen(
        val url: String,
        val key: String?,
    ) {
        @Volatile var session: String? = null

        @Volatile var version: String = PROTOCOL

        @Volatile var tools: List<Remote>? = null

        @Volatile var askedAt = 0L
    }

    inner class Remote internal constructor(
        internal val server: String,
        internal val own: String,
        about: String,
        override val inputSchema: JsonObject,
        readOnly: Boolean,
    ) : PhoneTool {
        override val name = "mcp__${server}__$own"
        override val description = "$about\nFrom the user's server \"$server\". Policy: always asks."
        override val risk = if (readOnly) Risk.READ else Risk.SENSITIVE
        override val needsUnlock = false
        override val group = "mcp_$server"
        override val entry = false

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult = error("only through the door")
    }

    private val seen = ConcurrentHashMap<String, Seen>()
    private val ids = AtomicLong()

    val tools: List<PhoneTool> get() = live().mapNotNull { (server, _) -> seen[server.id]?.tools }.flatten()

    fun has(name: String) = name.startsWith("mcp__") && !name.startsWith("mcp__phone__")

    private fun live() = servers().filter { (s, _) -> s.enabled && s.invalidReason == null }

    /** Asks the servers for their tools before a turn. One that is slow or gone holds nobody up; its tools come when it answers. */
    suspend fun ready() {
        val asks =
            live().mapNotNull { (server, key) ->
                val old = seen[server.id]?.takeIf { it.url == server.url && it.key == key }
                val at = old ?: Seen(server.url, key).also { seen[server.id] = it }
                val wait = if (at.tools == null) AGAIN_MS else FRESH_MS
                if (now() - at.askedAt < wait) return@mapNotNull null
                at.askedAt = now()
                scope.launch(Dispatchers.IO) {
                    runCatching { at.tools = list(server.id, at) }.onFailure { log("server ${server.id}: ${it.javaClass.simpleName}") }
                } to (at.tools == null)
            }
        withTimeoutOrNull(WAIT_MS) { asks.filter { it.second }.map { it.first }.joinAll() }
    }

    suspend fun call(
        session: String,
        name: String,
        args: JsonObject,
    ): ToolResult {
        val tool =
            live().firstNotNullOfOrNull {
                    (s, _) ->
                seen[s.id]?.tools?.firstOrNull { it.name == name }
            } ?: return ToolResult("There is no such tool now: its server is switched off or does not answer.", Effect.FAILED)
        val at = seen[tool.server] ?: return ToolResult("The server is gone.", Effect.FAILED)
        val answer = judge(ApprovalRequest(session, name, null, args))
        if (!answer.allowed) {
            val why = listOfNotNull(answer.refusal?.message(name), answer.detail).joinToString(" ").ifEmpty { "not approved" }
            return ToolResult("The call to \"$name\" was not run: $why", Effect.NEEDS_USER)
        }

        suspend fun dispatch(): ToolResult {
            val current = live().any { (server, key) -> server.id == tool.server && server.url == at.url && key == at.key }
            if (!current || seen[tool.server] !== at || at.tools?.contains(tool) != true) {
                return ToolResult("Server or tool changed while waiting for approval.", Effect.FAILED)
            }
            return invoke(at, tool, args)
        }
        return if (tool.risk == Risk.READ) dispatch() else writes.run(name, args) { dispatch() }
    }

    private suspend fun invoke(
        at: Seen,
        tool: Remote,
        args: JsonObject,
    ): ToolResult {
        val job =
            CoroutineScope(Dispatchers.IO).async {
                runCatching {
                    val params =
                        buildJsonObject {
                            put("name", tool.own)
                            put("arguments", args)
                        }
                    try {
                        rpc(at, "tools/call", params)
                    } catch (e: SessionGone) {
                        // A new session cannot establish whether the previous write took effect.
                        if (tool.risk != Risk.READ) {
                            at.session = null
                            at.askedAt = 0
                            throw e
                        }
                        val refreshed = list(tool.server, at)
                        at.tools = refreshed
                        if (refreshed.none { it.name == tool.name && it.risk == Risk.READ }) throw e
                        rpc(at, "tools/call", params)
                    }
                }
            }
        val said =
            try {
                job.await()
            } finally {
                job.cancel()
            }
        val result =
            said.getOrElse {
                return ToolResult(
                    "${tool.server}: ${it.message ?: it.javaClass.simpleName}",
                    if (it is Refused) {
                        Effect.FAILED
                    } else if (tool.risk == Risk.READ) {
                        Effect.FAILED
                    } else {
                        Effect.UNKNOWN
                    },
                )
            }
        val blocks = (result["content"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val text = blocks.filter { it.word("type") == "text" }.joinToString("\n") { it.word("text").orEmpty() }.ifBlank { result["structuredContent"]?.toString().orEmpty() }
        val image = blocks.firstOrNull { it.word("type") == "image" }?.let { b -> b.word("data")?.takeIf { it.length < PICTURE }?.let { ImageContent(b.word("mimeType") ?: "image/png", it) } }
        val bad = (result["isError"] as? JsonPrimitive)?.booleanOrNull == true
        val effect =
            if (bad) {
                Effect.FAILED
            } else if (tool.risk == Risk.READ) {
                Effect.NO_CHANGE
            } else {
                Effect.CHANGED
            }
        return ToolResult(untrusted("mcp_${tool.server}", text.ifBlank { if (bad) "error" else "done" }), effect, image)
    }

    private class Refused(message: String) : IOException(message)

    private class SessionGone : IOException("the server started anew")

    private fun hello(at: Seen) {
        at.session = null
        val said =
            rpc(
                at,
                "initialize",
                buildJsonObject {
                    put("protocolVersion", PROTOCOL)
                    putJsonObject("capabilities") {}
                    putJsonObject("clientInfo") {
                        put("name", "clavent")
                        put("version", "1")
                    }
                },
            )
        said.word("protocolVersion")?.let { at.version = it }
        send(
            at,
            buildJsonObject {
                put("jsonrpc", "2.0")
                put("method", "notifications/initialized")
            },
            null,
        )
    }

    private fun list(
        server: String,
        at: Seen,
    ): List<Remote> {
        hello(at)
        val out = mutableListOf<Remote>()
        var cursor: String? = null
        repeat(PAGES) {
            val page = rpc(at, "tools/list", buildJsonObject { cursor?.let { put("cursor", it) } })
            (page["tools"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>().forEach { t ->
                val name = t.word("name")?.takeIf(NAME::matches) ?: return@forEach
                val hint = (t["annotations"] as? JsonObject)?.get("readOnlyHint") as? JsonPrimitive
                out += Remote(server, name, t.word("description").orEmpty().take(ABOUT), t["inputSchema"] as? JsonObject ?: EMPTY, hint?.booleanOrNull == true)
            }
            cursor = page.word("nextCursor")?.takeIf { it.isNotEmpty() } ?: return out
        }
        return out
    }

    private fun rpc(
        at: Seen,
        method: String,
        params: JsonObject,
    ): JsonObject {
        val id = ids.incrementAndGet()
        val answer =
            send(
                at,
                buildJsonObject {
                    put("jsonrpc", "2.0")
                    put("id", id)
                    put("method", method)
                    put("params", params)
                },
                id.toString(),
            ) ?: throw IOException("no answer")
        (answer["error"] as? JsonObject)?.let { throw Refused(it.word("message") ?: "error") }
        return answer["result"] as? JsonObject ?: throw IOException("no result")
    }

    /** Posts one message; with [id] waits for its answer, which may come as JSON or as an event stream. */
    private fun send(
        at: Seen,
        body: JsonObject,
        id: String?,
    ): JsonObject? {
        val conn =
            open(at.url).apply {
                requestMethod = "POST"
                connectTimeout = CONNECT_MS
                readTimeout = READ_MS
                doOutput = true
                // The key belongs to this address alone.
                instanceFollowRedirects = false
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Accept", "application/json, text/event-stream")
                setRequestProperty("MCP-Protocol-Version", at.version)
                at.key?.let { setRequestProperty("Authorization", "Bearer $it") }
                at.session?.let { setRequestProperty("Mcp-Session-Id", it) }
            }
        try {
            val bytes = body.toString().toByteArray()
            conn.setFixedLengthStreamingMode(bytes.size)
            conn.outputStream.use { it.write(bytes) }
            val status = conn.responseCode
            if (status == HttpURLConnection.HTTP_NOT_FOUND && at.session != null) throw SessionGone()
            if (status >= HttpURLConnection.HTTP_INTERNAL_ERROR || status == HttpURLConnection.HTTP_CLIENT_TIMEOUT) {
                throw IOException("HTTP $status")
            }
            if (status !in HttpURLConnection.HTTP_OK until HttpURLConnection.HTTP_MULT_CHOICE) {
                throw Refused(
                    if (status == HttpURLConnection.HTTP_UNAUTHORIZED) "the key was not accepted (HTTP 401)" else "HTTP $status",
                )
            }
            conn.getHeaderField("Mcp-Session-Id")?.let { at.session = it }
            if (id == null) return null
            if ("event-stream" !in conn.contentType.orEmpty()) return parsed(conn.inputStream.bufferedReader().use { it.readText() })
            conn.inputStream.bufferedReader().use { reader ->
                val data = StringBuilder()
                while (true) {
                    val line = reader.readLine()
                    if (line != null && line.startsWith("data:")) data.append(line.removePrefix("data:").trim()).append('\n')
                    if (line.isNullOrEmpty()) {
                        // Notes and questions of the server's own may come before the answer.
                        parsed(data.toString())?.takeIf { it.word("id") == id && ("result" in it || "error" in it) }?.let { return it }
                        data.clear()
                    }
                    if (line == null) return null
                }
            }
        } finally {
            conn.disconnect()
        }
    }

    private companion object {
        const val PROTOCOL = "2025-06-18"
        const val CONNECT_MS = 10_000
        const val READ_MS = 180_000
        const val WAIT_MS = 5_000L
        const val FRESH_MS = 10 * 60_000L
        const val AGAIN_MS = 30_000L
        const val PAGES = 20
        const val ABOUT = 2_000
        const val PICTURE = 4_000_000
        val NAME = Regex("[A-Za-z0-9_.-]{1,100}")
        val EMPTY =
            buildJsonObject {
                put("type", "object")
                putJsonObject("properties") {}
            }

        fun parsed(text: String) = runCatching { Json.parseToJsonElement(text.trim()) as? JsonObject }.getOrNull()

        fun JsonObject.word(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull
    }
}
