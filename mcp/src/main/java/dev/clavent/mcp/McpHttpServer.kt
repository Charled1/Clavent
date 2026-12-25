package dev.clavent.mcp

import dev.clavent.policy.TaskCalls
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.header
import io.ktor.server.request.receiveText
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.RoutingCall
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URI
import java.security.MessageDigest

/** Streamable HTTP transport, bound to loopback only and guarded by a bearer token (ADR-0002). */
class McpHttpServer(
    private val handler: McpRequestHandler,
    private val token: () -> String,
    private val port: Int = 0,
    private val taskCalls: TaskCalls = TaskCalls.shared,
    private val chatTurns: ChatTurns = ChatTurns.shared,
    // G2/A1 seam: the diagnostic log stays app-side (DiagLog is Android-bound); the host passes its error logger in.
    private val logError: (String, String, Throwable?) -> Unit = { _, _, _ -> },
) {
    @Volatile private var server: EmbeddedServer<*, *>? = null

    /** Test seam: runs after the probe bind released the port, before Ktor binds it (the bind race). */
    internal var afterProbeBind: () -> Unit = {}

    /** The port actually bound by [start] (the requested port, or an ephemeral fallback); null when not live. */
    @Volatile var boundPort: Int? = null
        private set

    /**
     * Binds the loopback port; true only when this server is the one holding a listener (ADR-0065/F2).
     * A second call while running is a no-op, so a repeated service start never opens a second listener
     * in this process. Production requests no port (0): the OS assigns an ephemeral loopback port
     * (ADR-0072), so no local app can predict or squat it. An explicitly requested port is tried first
     * through [BindRetry] and falls back to ephemeral when it stays busy; either way [boundPort] says
     * which port this server holds — the engine is only ever handed it after an HMAC probe (see
     * [PhoneMcpEndpoint]). A total bind failure is reported through
     * [logError] and leaves [live] unchanged: this instance never held a listener, so it
     * must not clear the flag for another instance that is still running.
     */
    @Synchronized fun start(): Boolean {
        if (server != null) return boundPort != null
        val startedPair = bindRequested() ?: bindEphemeral()
        if (startedPair == null) {
            server = null
            boundPort = null
        } else {
            server = startedPair.first
            boundPort = startedPair.second
            acquireLive()
        }
        return startedPair != null
    }

    /** The requested port through [BindRetry] backoff, or null (logged) when it stays busy. */
    private fun bindRequested(): Pair<EmbeddedServer<*, *>, Int>? {
        if (port == 0) return null
        val outcome =
            BindRetry.run {
                // Probe first: a busy port fails here, on this thread, instead of inside Ktor's
                // accept coroutine, whose BindException would otherwise escape as uncaught.
                probeBind(port)
                afterProbeBind()
                build(port).start(wait = false)
            }
        val srv = outcome.getOrNull()
        return if (srv == null) {
            logError(
                "mcp",
                "phone-mcp did not bind port $port; falling back to an ephemeral port instead",
                outcome.exceptionOrNull(),
            )
            null
        } else {
            resolvedPort(srv, port, logError)?.let { srv to it } ?: run {
                logError(
                    "mcp",
                    "phone-mcp started without a resolved port on $port; falling back to an ephemeral port",
                    null,
                )
                runCatching { srv.stop(gracePeriodMillis = STOP_GRACE_MS, timeoutMillis = STOP_TIMEOUT_MS) }
                null
            }
        }
    }

    /** An OS-assigned ephemeral port; [resolvedPort] reports the port actually bound. */
    private fun bindEphemeral(): Pair<EmbeddedServer<*, *>, Int>? {
        val srv = startEphemeralOrNull({ build(0).start(wait = false) }, logError) ?: return null
        val bound = resolvedPort(srv, 0, logError)
        if (bound == null) {
            logError("mcp", "phone-mcp started without a resolved ephemeral port", null)
            runCatching { srv.stop(gracePeriodMillis = STOP_GRACE_MS, timeoutMillis = STOP_TIMEOUT_MS) }
        }
        return bound?.let { srv to it }
    }

    private fun build(bindPort: Int): EmbeddedServer<*, *> {
        val bindContext = bindExceptionContext(bindPort, logError)
        return CoroutineScope(bindContext).embeddedServer(
            CIO,
            host = "127.0.0.1",
            port = bindPort,
            parentCoroutineContext = bindContext,
        ) {
            routing {
                post("/mcp") {
                    // Constant-time comparison so the bearer token cannot be recovered byte by byte (S-3).
                    val presented = call.request.header(HttpHeaders.Authorization)
                    val expected = "Bearer ${token()}".toByteArray()
                    val main = presented != null && MessageDigest.isEqual(expected, presented.toByteArray())
                    // A dsh task run's own token: its calls run inside the run's grant (allow-list, never asked).
                    val grant = if (main) null else taskCalls.grantFor(presented)
                    if (!main && grant == null) {
                        call.respond(HttpStatusCode.Unauthorized)
                        return@post
                    }
                    // DNS-rebinding guard: browsers send Origin, CLI clients do not.
                    val origin = call.request.header(HttpHeaders.Origin)
                    if (origin != null && !isLoopbackOrigin(origin)) {
                        call.respond(HttpStatusCode.Forbidden)
                        return@post
                    }
                    // Bound the body before parsing it: a huge payload must not be held in memory (S-3).
                    val body = readBody(call) ?: return@post
                    val message =
                        try {
                            Json.parseToJsonElement(body)
                        } catch (e: SerializationException) {
                            call.respond(HttpStatusCode.BadRequest)
                            return@post
                        }
                    // Policy checks run before a tool's own try/catch; never let them become an HTTP 500.
                    val response =
                        try {
                            if (grant == null) {
                                // Main-token calls belong to the most recently begun chat turn (audit C.11);
                                // the stamp carries that chat's session and its own current generation.
                                val turnSession = chatTurns.session
                                val turn = TaskCalls.ChatTurn(chatTurns.current(turnSession), turnSession)
                                withContext(TaskCalls.PhoneMcp() + turn) { handler.handle(message) }
                            } else {
                                withContext(TaskCalls.PhoneMcp() + grant) { handler.handle(message) }
                            }
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            logError("mcp", "Request failed", e)
                            call.respond(HttpStatusCode.InternalServerError, e.javaClass.simpleName)
                            return@post
                        }
                    if (response == null) {
                        call.respond(HttpStatusCode.Accepted)
                    } else {
                        call.respondText(response.toString(), ContentType.Application.Json)
                    }
                }
                get("/mcp") { call.respond(HttpStatusCode.MethodNotAllowed) }
                get(PhoneMcpEndpoint.PROBE_PATH) { handleProbe(call) }
            }
        }
    }

    /** F2 probe (ADR-0065): proves this listener knows a credential without ever sending it. */
    private suspend fun handleProbe(call: RoutingCall) {
        val nonce = call.request.queryParameters["nonce"]
        val proof = call.request.header(PhoneMcpEndpoint.PROBE_HEADER)
        // The token that verified the client's proof (main token, else a live task token). The
        // proof is bound to the port this server actually resolved (P-2): a proof minted for
        // another port (e.g. relayed from the real listener elsewhere) never verifies here.
        val bound = boundPort
        val matched =
            when {
                nonce == null || bound == null -> null
                PhoneMcpEndpoint.matches(token(), bound, nonce, proof) -> token()
                else -> taskCalls.matchingToken(nonce, proof, bound)
            }
        val serverProof =
            matched?.let { matchedToken ->
                bound?.let { boundPortValue ->
                    nonce?.let { PhoneMcpEndpoint.serverProofHex(matchedToken, boundPortValue, it) }
                }
            }
        when {
            nonce == null || nonce.length !in MIN_PROBE_NONCE_LENGTH..MAX_PROBE_NONCE_LENGTH ->
                call.respond(HttpStatusCode.BadRequest)
            serverProof != null -> {
                call.response.headers.append(PhoneMcpEndpoint.PROBE_HEADER, serverProof)
                call.respondText("ok")
            }
            else -> call.respond(HttpStatusCode.Forbidden)
        }
    }

    /** The request body, or null (after a 413) when it exceeds [MAX_BODY_BYTES], declared or actual. */
    private suspend fun readBody(call: RoutingCall): String? {
        val declared = call.request.header(HttpHeaders.ContentLength)?.toLongOrNull()
        val text = if (declared != null && declared > MAX_BODY_BYTES) null else call.receiveText()
        if (text == null || text.length > MAX_BODY_BYTES) call.respond(HttpStatusCode.PayloadTooLarge)
        return text?.takeIf { it.length <= MAX_BODY_BYTES }
    }

    /**
     * Stops the listener and releases the port; the reference is always cleared, even if stopping throws.
     * Only a server that was actually running releases its claim on [live]: stopping an idle or
     * already-stopped instance must not report "not live" while another instance still serves.
     */
    @Synchronized fun stop() {
        val wasRunning = server != null
        try {
            server?.stop(gracePeriodMillis = 500, timeoutMillis = 2000)
        } finally {
            server = null
            boundPort = null
            if (wasRunning) releaseLive()
        }
    }

    companion object {
        // No fixed default port (ADR-0072): 0 = OS-assigned ephemeral; see the constructor.

        /**
         * Whether phone-mcp is listening, for the settings status card (Tasarım 5). True while at
         * least one instance in this process holds a listener: a successful start claims it and
         * stopping that server releases it, while a failed start or a stop of a non-running
         * instance never changes it.
         */
        val live = MutableStateFlow(false)

        private val liveLock = Any()

        /** Servers currently holding a listener, guarded by [liveLock]; [live] mirrors `> 0`. */
        private var liveInstances = 0

        internal fun acquireLive() {
            synchronized(liveLock) {
                liveInstances++
                live.value = true
            }
        }

        internal fun releaseLive() {
            synchronized(liveLock) {
                if (liveInstances > 0) liveInstances--
                live.value = liveInstances > 0
            }
        }

        const val MAX_BODY_BYTES = 1_000_000
        const val MIN_PROBE_NONCE_LENGTH = 8
        const val MAX_PROBE_NONCE_LENGTH = 128
        const val STOP_GRACE_MS = 500L
        const val STOP_TIMEOUT_MS = 2000L

        fun isLoopbackOrigin(origin: String): Boolean {
            val host = runCatching { URI(origin).host }.getOrNull() ?: return false
            return host == "127.0.0.1" || host == "localhost" || host == "[::1]"
        }
    }
}

/**
 * The port [srv] actually bound, read from its resolved connectors. Ktor/CIO binds asynchronously:
 * a taken port can surface here as a JobCancellationException caused by the BindException; only a
 * genuine cancellation of this call may propagate.
 */
private fun resolvedPort(
    srv: EmbeddedServer<*, *>,
    bindPort: Int,
    logError: (String, String, Throwable?) -> Unit,
): Int? =
    resolveBoundPort(bindPort, logError) {
        kotlinx.coroutines.runBlocking { srv.engine.resolvedConnectors() }.firstOrNull()?.port
    }

/**
 * [start]s the ephemeral-port server, or null (logged) when the bind fails. Ktor CIO can surface a
 * failed bind from start() as a CancellationException caused by the IO failure rather than the
 * failure itself, so that shape maps to null too (same rule as [resolveBoundPort]); only a
 * genuine cancellation of this call propagates. Never throws a bind failure out of [McpHttpServer.start].
 */
internal fun <T> startEphemeralOrNull(
    start: () -> T,
    logError: (String, String, Throwable?) -> Unit,
): T? =
    try {
        start()
    } catch (e: kotlinx.coroutines.CancellationException) {
        if (!hasIoCause(e)) throw e
        logError("mcp", "phone-mcp bind on an ephemeral port failed", e)
        null
    } catch (e: IOException) {
        logError("mcp", "phone-mcp bind on an ephemeral port failed", e)
        null
    }

/**
 * The bound port from [resolve] (the connector Ktor resolved), or null when no connector resolved
 * or the bind failed with an IO cause. Null is the caller's signal to fall back (requested port →
 * ephemeral, ephemeral → not live); the requested [bindPort] is never reported as bound on its own.
 */
internal fun resolveBoundPort(
    bindPort: Int,
    logError: (String, String, Throwable?) -> Unit,
    resolve: () -> Int?,
): Int? {
    return try {
        resolve()?.takeIf { it != 0 }
    } catch (e: kotlinx.coroutines.CancellationException) {
        if (!hasIoCause(e)) throw e
        logError("mcp", "phone-mcp bind on port $bindPort failed", e)
        null
    } catch (e: IOException) {
        logError("mcp", "phone-mcp bind on port $bindPort failed", e)
        null
    }
}

private fun hasIoCause(e: Throwable): Boolean {
    var cause: Throwable? = e
    while (cause != null) {
        if (cause is IOException) return true
        cause = cause.cause
    }
    return false
}

/**
 * Binds loopback [bindPort] with a plain [ServerSocket] and releases it at once, so a
 * busy port is recognised on the calling thread (as a retryable [java.net.BindException] for
 * [BindRetry]) instead of inside Ktor CIO's accept coroutine. A port taken between this probe
 * and Ktor's own bind is still covered by the handler installed in [McpHttpServer.build].
 */
private fun probeBind(bindPort: Int) {
    val probe = ServerSocket(bindPort, 0, InetAddress.getByName("127.0.0.1"))
    probe.close()
}

/**
 * The handler in the engine's parent coroutine context. Ktor CIO binds on its own accept
 * coroutine: a busy port surfaces there, not from start(), and without a handler the
 * BindException escapes as uncaught (crashing the app, or failing the next runTest in the same
 * JVM). This handler logs and swallows bind IO failures; the caller still learns about the
 * failure through the server job and falls back as before. The port probe in
 * [McpHttpServer.bindRequested] keeps this a backstop for the bind race only.
 */
private fun bindExceptionContext(
    bindPort: Int,
    logError: (String, String, Throwable?) -> Unit,
): CoroutineExceptionHandler =
    CoroutineExceptionHandler { _, exception ->
        if (hasIoCause(exception)) {
            logError("mcp", "phone-mcp bind failed on port $bindPort", exception)
        } else {
            throw exception
        }
    }
