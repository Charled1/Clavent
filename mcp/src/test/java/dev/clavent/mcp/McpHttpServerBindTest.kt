package dev.clavent.mcp

import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.BindException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A busy requested port must never leak Ktor CIO's bind failure as an uncaught coroutine
 * exception: [McpHttpServer.start] already handles it (retry, then ephemeral fallback), so
 * nothing may reach the thread's default uncaught-exception handler either.
 */
class McpHttpServerBindTest {
    @Test
    fun `starting on a busy port delivers no uncaught exception and falls back`() {
        val occupier = ServerSocket(0)
        val seenUncaught = CopyOnWriteArrayList<Throwable>()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, throwable -> seenUncaught += throwable }
        val busy =
            McpHttpServer(McpRequestHandler { null }, { "secret" }, occupier.localPort)
        try {
            assertTrue(busy.start())
            val bound = busy.boundPort
            assertTrue("bound port was $bound", bound != null && bound != occupier.localPort)
        } finally {
            busy.stop()
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            occupier.close()
        }
        // The failed accept jobs run on Dispatchers.IO; give any late delivery a chance to land.
        Thread.sleep(SETTLE_MS)
        assertTrue("uncaught exceptions reached the default handler: $seenUncaught", seenUncaught.isEmpty())
    }

    /**
     * P-1: a racer that grabs the requested port between the probe bind and Ktor's own bind must
     * not be reported as bound there. The bound port has to come from the connector Ktor actually
     * resolved, so the start falls back to an ephemeral port this server really holds (probed),
     * and [McpHttpServer.live] is true only for that confirmed bind.
     */
    @Test
    fun `bind race lost after the probe falls back instead of reporting the requested port`() {
        val requestedPort = ServerSocket(0).use { it.localPort }
        var occupier: ServerSocket? = null
        val seenUncaught = CopyOnWriteArrayList<Throwable>()
        val previousHandler = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, throwable -> seenUncaught += throwable }
        val raced = McpHttpServer(McpRequestHandler { null }, { "secret" }, requestedPort)
        raced.afterProbeBind = {
            if (occupier == null) {
                occupier = ServerSocket(requestedPort, 1, InetAddress.getByName("127.0.0.1"))
            }
        }
        try {
            assertTrue(raced.start())
            val bound = raced.boundPort
            assertTrue("bound port was $bound", bound != null && bound != requestedPort)
            assertTrue(McpHttpServer.live.value)
            assertProbeAnswers(bound!!)
        } finally {
            raced.stop()
            Thread.setDefaultUncaughtExceptionHandler(previousHandler)
            occupier?.close()
        }
        assertEquals(null, raced.boundPort)
        Thread.sleep(SETTLE_MS)
        assertTrue("uncaught exceptions reached the default handler: $seenUncaught", seenUncaught.isEmpty())
    }

    /**
     * P-1 unit level: when Ktor resolves no connector (bind lost asynchronously, connector list
     * empty, or port still 0) the requested port must not be reported as bound — null is what
     * sends the caller down the ephemeral fallback instead of a dead port file.
     */
    @Test
    fun `an unresolved connector never reports the requested port as bound`() {
        val requestedPort = ServerSocket(0).use { it.localPort }
        val logged = mutableListOf<Throwable?>()
        val logError: (String, String, Throwable?) -> Unit = { _, _, e -> logged += e }
        assertEquals(requestedPort, resolveBoundPort(requestedPort, logError) { requestedPort })
        assertEquals(null, resolveBoundPort(requestedPort, logError) { null })
        assertEquals(null, resolveBoundPort(requestedPort, logError) { 0 })
        assertEquals(null, resolveBoundPort(requestedPort, logError) { bindCancelled() })
        assertEquals(null, resolveBoundPort(requestedPort, logError) { bindFailed() })
        assertEquals(2, logged.size)
        assertThrows(CancellationException::class.java) {
            resolveBoundPort(requestedPort, logError) { cancelled() }
        }
    }

    /**
     * Ktor CIO surfaces a failed bind from start() as a JobCancellationException caused by the
     * BindException (the server job is cancelled by its own failing child; which of the two
     * completions lands first is a race). The ephemeral path must map that to "not started"
     * exactly like a bare IOException — never throw a CancellationException out of the
     * non-suspending start() — while a genuine cancellation still propagates.
     */
    @Test
    fun `an ephemeral bind failure wrapped in cancellation is not-started, not thrown`() {
        val logged = mutableListOf<Throwable?>()
        val logError: (String, String, Throwable?) -> Unit = { _, _, e -> logged += e }
        assertNull(startEphemeralOrNull({ bindCancelled() }, logError))
        assertNull(startEphemeralOrNull({ throw BindException("in use") }, logError))
        assertEquals("up", startEphemeralOrNull({ "up" }, logError))
        assertEquals(2, logged.size)
        assertThrows(CancellationException::class.java) {
            startEphemeralOrNull({ cancelled() }, logError)
        }
    }

    /**
     * ADR-0072: a default-constructed server (the production wiring passes no port) must bind an
     * OS-assigned ephemeral port, never a predictable fixed one; the bearer token stays the gate.
     */
    @Test
    fun `default server binds an ephemeral port and still rejects bad tokens`() {
        val server = McpHttpServer(McpRequestHandler { null }, { "secret" })
        try {
            assertTrue(server.start())
            val bound = server.boundPort
            assertTrue("bound port was $bound", bound != null && bound != 8765)
            assertEquals(401, postStatus(bound!!, token = null))
            assertEquals(401, postStatus(bound, token = "wrong"))
            assertEquals(202, postStatus(bound, token = "secret"))
        } finally {
            server.stop()
        }
    }

    /**
     * [McpHttpServer.live] is process-global, so it must track whether any server is listening,
     * not whichever instance happened to stop last: stopping the older of two running servers
     * must not report "not live" while the newer one still serves. Forcing that interleaving
     * here is what made the raced-bind assertion flaky when other tests in the same JVM
     * started and stopped their own servers around it.
     */
    @Test
    fun `stopping an older server does not clear live while a newer server runs`() {
        val older = McpHttpServer(McpRequestHandler { null }, { "secret" })
        val newer = McpHttpServer(McpRequestHandler { null }, { "secret" })
        try {
            assertTrue(older.start())
            assertTrue(newer.start())
            older.stop()
            older.stop()
            assertTrue(McpHttpServer.live.value)
            val bound = newer.boundPort
            assertTrue("bound port was $bound", bound != null)
            assertProbeAnswers(bound!!)
        } finally {
            newer.stop()
            older.stop()
        }
        assertEquals(null, newer.boundPort)
    }

    @Test
    fun `stopping a server that never started does not clear live`() {
        val running = McpHttpServer(McpRequestHandler { null }, { "secret" })
        val idle = McpHttpServer(McpRequestHandler { null }, { "secret" })
        try {
            assertTrue(running.start())
            idle.stop()
            assertTrue(McpHttpServer.live.value)
            val bound = running.boundPort
            assertTrue("bound port was $bound", bound != null)
            assertProbeAnswers(bound!!)
        } finally {
            running.stop()
        }
    }

    /**
     * Verifies the listener through the contract production uses: [PhoneMcpWait.awaitVerified]
     * re-probes within its budget because a single probe can legitimately fail once while the
     * server is still coming up (device 2026-12-13, see PhoneMcpWait). A single-shot probe here
     * coupled these assertions to PhoneMcpEndpoint's 2 s launch timeout: first-request handling
     * on a cold CIO server plus load-induced scheduling delay can exceed it, which flaked the
     * bind-race test ~1 run in 6 under load. A dead or wrong listener still never verifies.
     */
    private fun assertProbeAnswers(port: Int) {
        var lastError: String? = null
        val verified =
            PhoneMcpWait.awaitVerified(
                readPort = { port },
                probe = {
                    PhoneMcpEndpoint.probe(it, "secret") { e ->
                        lastError = "${e.javaClass.simpleName}: ${e.message}"
                    }
                },
            )
        assertTrue("server on $port must answer the probe (last error: $lastError)", verified != null)
    }

    private fun postStatus(
        port: Int,
        token: String?,
    ): Int {
        val conn = URL("http://127.0.0.1:$port/mcp").openConnection() as HttpURLConnection
        conn.requestMethod = "POST"
        conn.doOutput = true
        conn.setRequestProperty("Content-Type", "application/json")
        token?.let { conn.setRequestProperty("Authorization", "Bearer $it") }
        conn.outputStream.use { it.write("""{"jsonrpc":"2.0","id":1,"method":"ping"}""".toByteArray()) }
        val code = conn.responseCode
        conn.disconnect()
        return code
    }

    private fun bindCancelled(): Int? = throw CancellationException("bind failed", BindException("in use"))

    private fun bindFailed(): Int = throw BindException("in use")

    private fun cancelled(): Int? = throw CancellationException("stop")

    private companion object {
        const val SETTLE_MS = 500L
    }
}
