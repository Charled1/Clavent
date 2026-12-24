package dev.clavent.mcp

import com.sun.net.httpserver.HttpServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.util.concurrent.Executors

class LocalMcpProbeTest {
    @Test fun `answers server info and tools from a loopback mcp server`() {
        var sawSessionOnToolsList = false
        var sawAuthOnInitialize = false
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val executor = Executors.newCachedThreadPool { runnable -> Thread(runnable).apply { isDaemon = true } }
        server.executor = executor
        server.createContext("/mcp") { exchange ->
            val body = exchange.requestBody.readBytes().toString(Charsets.UTF_8)
            val bytes =
                when {
                    body.contains("\"initialize\"") -> {
                        sawAuthOnInitialize = exchange.requestHeaders.getFirst("Authorization") == "Bearer tok-1"
                        exchange.responseHeaders.set("Mcp-Session-Id", "session-42")
                        """{"jsonrpc":"2.0","id":1,"result":{"protocolVersion":"2025-03-18",""" +
                            """"capabilities":{},"serverInfo":{"name":"tiny-py","version":"1.2.3"}}}"""
                    }
                    body.contains("tools/list") -> {
                        sawSessionOnToolsList = exchange.requestHeaders.getFirst("Mcp-Session-Id") == "session-42"
                        """{"jsonrpc":"2.0","id":2,"result":{"tools":[{"name":"run_python"},{"name":"echo"}]}}"""
                    }
                    else -> {
                        exchange.sendResponseHeaders(202, -1)
                        exchange.close()
                        return@createContext
                    }
                }.toByteArray(Charsets.UTF_8)
            exchange.responseHeaders.set("Content-Type", "application/json")
            exchange.sendResponseHeaders(200, bytes.size.toLong())
            exchange.responseBody.use { it.write(bytes) }
            exchange.close()
        }
        server.start()
        try {
            val url = "http://127.0.0.1:${server.address.port}/mcp"
            val outcome = LocalMcpProbe.check(url, token = "tok-1", timeoutMs = 5_000)
            assertTrue(outcome.toString(), outcome is LocalMcpProbe.Outcome.Ok)
            val ok = outcome as LocalMcpProbe.Outcome.Ok
            assertEquals("tiny-py", ok.serverName)
            assertEquals("1.2.3", ok.serverVersion)
            assertEquals(listOf("run_python", "echo"), ok.tools)
            assertTrue(sawSessionOnToolsList)
            assertTrue(sawAuthOnInitialize)
        } finally {
            server.stop(0)
            executor.shutdownNow()
        }
    }

    @Test fun `a closed loopback port is unreachable, not a protocol error`() {
        val port = ServerSocket(0).use { it.localPort }
        val outcome = LocalMcpProbe.check("http://127.0.0.1:$port/mcp", token = null, timeoutMs = 2_000)
        assertEquals(LocalMcpProbe.Outcome.Failed(LocalMcpProbe.Failure.UNREACHABLE, null), outcome)
    }

    @Test fun `a non-loopback url is refused before any connection`() {
        val outcome = LocalMcpProbe.check("http://10.0.0.5:8800/mcp", token = null, timeoutMs = 500)
        assertNotNull(outcome)
        assertEquals(LocalMcpProbe.Failure.NOT_LOOPBACK, (outcome as LocalMcpProbe.Outcome.Failed).failure)
    }
}
