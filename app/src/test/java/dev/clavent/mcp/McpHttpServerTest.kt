package dev.clavent.mcp

import dev.clavent.tools.notify.NotifReadTool
import dev.clavent.tools.notify.NotificationStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

class McpHttpServerTest {
    private val port = freePort()
    private val server = McpHttpServer(McpHandler(listOf(NotifReadTool(NotificationStore())), testPolicy()), { "secret" }, port)

    @Before fun start() {
        server.start()
    }

    @After fun stop() = server.stop()

    private class Response(val code: Int, val body: String) {
        fun statusCode() = code

        fun body() = body
    }

    private fun post(
        body: String,
        token: String? = "secret",
        origin: String? = null,
    ): Response {
        val conn = URL("http://127.0.0.1:$port/mcp").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
        origin?.let { conn.setRequestProperty("Origin", it) }
        conn.outputStream.use { it.write(body.toByteArray()) }
        val code = conn.responseCode
        val text = (if (code < 400) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
        conn.disconnect()
        return Response(code, text)
    }

    @Test
    fun `rejects missing or wrong token`() {
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", token = null).statusCode())
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", token = "wrong").statusCode())
    }

    @Test
    fun `rejects foreign browser origin`() {
        assertEquals(403, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", origin = "https://evil.example").statusCode())
    }

    @Test
    fun `origin check matches the host exactly`() {
        assertTrue(McpHttpServer.isLoopbackOrigin("http://localhost:3000"))
        assertTrue(McpHttpServer.isLoopbackOrigin("http://127.0.0.1"))
        assertEquals(false, McpHttpServer.isLoopbackOrigin("http://localhost.evil.com"))
        assertEquals(false, McpHttpServer.isLoopbackOrigin("http://127.0.0.1.evil.com"))
        assertEquals(false, McpHttpServer.isLoopbackOrigin("not a url"))
    }

    @Test
    fun `answers requests and accepts notifications`() {
        val r = post("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""")
        assertEquals(200, r.statusCode())
        assertTrue(r.body().contains("notif_read"))
        assertEquals(202, post("""{"jsonrpc":"2.0","method":"notifications/initialized"}""").statusCode())
    }

    @Test
    fun `malformed json is a bad request`() {
        assertEquals(400, post("{not json").statusCode())
    }

    /** Sends a raw HTTP/1.1 request so header-only and chunked requests can be expressed exactly. */
    private fun rawStatus(request: ByteArray): Int {
        val socket = Socket("127.0.0.1", port)
        socket.soTimeout = 10_000
        try {
            socket.getOutputStream().apply {
                write(request)
                flush()
            }
            val line = socket.getInputStream().bufferedReader(Charsets.ISO_8859_1).readLine() ?: return -1
            return line.split(' ')[1].toInt()
        } finally {
            socket.close()
        }
    }

    @Test
    fun `declared content length over one megabyte is rejected before reading a body`() {
        val req =
            "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nAuthorization: Bearer secret\r\n" +
                "Content-Length: 2000000\r\nConnection: close\r\n\r\n"
        assertEquals(413, rawStatus(req.toByteArray(Charsets.ISO_8859_1)))
    }

    @Test
    fun `body over one megabyte without content length is rejected`() {
        val body = "x".repeat(McpHttpServer.MAX_BODY_BYTES + 1)
        val req =
            "POST /mcp HTTP/1.1\r\nHost: 127.0.0.1:$port\r\nAuthorization: Bearer secret\r\n" +
                "Content-Type: application/json\r\nTransfer-Encoding: chunked\r\nConnection: close\r\n\r\n" +
                "${Integer.toHexString(body.length)}\r\n$body\r\n0\r\n\r\n"
        assertEquals(413, rawStatus(req.toByteArray(Charsets.ISO_8859_1)))
    }

    private fun probe(
        targetPort: Int,
        nonce: String?,
        proof: String?,
    ): Int {
        val query = nonce?.let { "?nonce=$it" } ?: ""
        val conn = URL("http://127.0.0.1:$targetPort/phone-mcp/probe$query").openConnection() as HttpURLConnection
        conn.requestMethod = "GET"
        proof?.let { conn.setRequestProperty("X-Phone-Mcp-Probe", it) }
        val code = conn.responseCode
        conn.disconnect()
        return code
    }

    /** F2 (ADR-0065): the probe proves the listener knows the token without ever sending the token itself. */
    @Test
    fun `probe accepts only a proof made with the token`() {
        val nonce = "0123456789abcdef0123456789abcdef"
        assertEquals(200, probe(port, nonce, PhoneMcpEndpoint.proofHex("secret", port, nonce)))
        assertEquals(403, probe(port, nonce, PhoneMcpEndpoint.proofHex("wrong", port, nonce)))
        // P-2: a proof minted for a different port does not verify here.
        assertEquals(403, probe(port, nonce, PhoneMcpEndpoint.proofHex("secret", port + 1, nonce)))
        assertEquals(403, probe(port, nonce, null))
        assertEquals(400, probe(port, null, PhoneMcpEndpoint.proofHex("secret", port, nonce)))
        assertEquals(400, probe(port, "short", PhoneMcpEndpoint.proofHex("secret", port, "short")))
    }

    /**
     * ADR-0065: the BindRetry backoff on the requested port runs first; only when the port stays busy
     * does the server fall back to a free (ephemeral) port instead of not binding at all, and once the
     * requested port frees a restart binds it again.
     */
    @Test
    fun `a busy port does not crash start, is logged, falls back, and binds the port once it frees`() {
        val occupier = ServerSocket(0)
        val busyPort = occupier.localPort
        val errors = mutableListOf<String>()
        val busy =
            McpHttpServer(
                McpHandler(listOf(NotifReadTool(NotificationStore())), testPolicy()),
                { "secret" },
                busyPort,
                logError = { tag, message, _ -> errors += "$tag $message" },
            )
        try {
            assertTrue(busy.start())
            assertTrue(McpHttpServer.live.value)
            val bound = busy.boundPort
            assertTrue("bound port was $bound", bound != null && bound != busyPort)
            assertTrue(errors.any { it.contains("bind", ignoreCase = true) })
            busy.stop()
            assertEquals(null, busy.boundPort)
        } finally {
            occupier.close()
        }
        busy.start()
        try {
            assertTrue(McpHttpServer.live.value)
            assertEquals(busyPort, busy.boundPort)
        } finally {
            busy.stop()
        }
    }

    /** F2 (ADR-0065): a squatted fixed port must not stop the app binding elsewhere,
     * and the engine only gets that port. */
    @Test
    fun `start falls back to a free port when the requested one is taken`() {
        val squatter = ServerSocket(0)
        val other =
            McpHttpServer(
                McpHandler(listOf(NotifReadTool(NotificationStore())), testPolicy()),
                { "secret" },
                squatter.localPort,
            )
        try {
            assertTrue(other.start())
            val bound = other.boundPort
            assertTrue("bound port was $bound", bound != null && bound != squatter.localPort)
            assertTrue(PhoneMcpEndpoint.probe(bound!!, "secret"))
            assertFalse(PhoneMcpEndpoint.probe(bound, "wrong"))
        } finally {
            other.stop()
            squatter.close()
        }
    }

    @Test
    fun `wrong token is still rejected by the constant-time comparison`() {
        assertEquals(401, post("""{"jsonrpc":"2.0","id":1,"method":"ping"}""", token = "wrong").statusCode())
        assertEquals(200, post("""{"jsonrpc":"2.0","id":1,"method":"tools/list"}""").statusCode())
    }

    /**
     * Regression: a busy requested port must not leak Ktor CIO's BindException as an uncaught
     * coroutine exception. In the full suite that surfaced as UncaughtExceptionsBeforeTest in
     * the next runTest (PauseGateTest); on a device it can reach the default handler and crash.
     * runTest itself fails on uncaught exceptions it observes, and the handler capture covers
     * the thread-default path.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a busy port bind failure never escapes as an uncaught exception`() =
        runTest {
            val occupier = ServerSocket(0)
            val seenUncaught = CopyOnWriteArrayList<Throwable>()
            val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
            Thread.setDefaultUncaughtExceptionHandler { _, throwable -> seenUncaught += throwable }
            val busy =
                McpHttpServer(
                    McpHandler(listOf(NotifReadTool(NotificationStore())), testPolicy()),
                    { "secret" },
                    occupier.localPort,
                )
            try {
                assertTrue(busy.start())
                // The failed accept jobs run on Dispatchers.IO; give any late delivery a chance to land.
                Thread.sleep(500)
            } finally {
                busy.stop()
                Thread.setDefaultUncaughtExceptionHandler(previousHandler)
                occupier.close()
            }
            assertTrue("uncaught exceptions escaped: $seenUncaught", seenUncaught.isEmpty())
        }
}

/** A currently-free loopback port (bind to zero, then release) so parallel worktrees never collide. */
private fun freePort(): Int = ServerSocket(0).use { it.localPort }
