package dev.clavent.keepalive

import dev.clavent.mcp.McpHttpServer
import dev.clavent.mcp.McpRequestHandler
import dev.clavent.mcp.PhoneMcpBindGate
import dev.clavent.mcp.PhoneMcpEndpoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * ADR-0065/F2 wiring, ADR-0072 port: [bindPhoneMcp] records the port this server actually bound
 * (now an ephemeral one, never the fixed legacy port) for the engine launch probe, and clears any
 * stale record when there is no listener to hand out.
 */
class PhoneMcpBindPortFileTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `a successful bind records the actually bound port`() {
        val files = tmp.newFolder("files")
        val server = McpHttpServer(McpRequestHandler { null }, { "secret" })
        try {
            bindPhoneMcp(server, files, PhoneMcpBindGate()) { true }
            val bound = server.boundPort
            assertTrue("bound port was $bound", bound != null && bound != 8765)
            val portFile = File(files, PhoneMcpEndpoint.FILE_NAME)
            assertEquals(bound, PhoneMcpEndpoint.readPort(portFile))
        } finally {
            server.stop()
        }
    }

    @Test fun `a missing server clears any stale port record`() {
        val files = tmp.newFolder("files")
        val portFile = File(files, PhoneMcpEndpoint.FILE_NAME)
        PhoneMcpEndpoint.writePort(portFile, 19001)
        bindPhoneMcp(null, files, PhoneMcpBindGate()) { true }
        assertFalse(portFile.exists())
        assertEquals(null, PhoneMcpEndpoint.readPort(portFile))
    }
}
