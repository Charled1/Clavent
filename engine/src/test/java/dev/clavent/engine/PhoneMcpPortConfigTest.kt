package dev.clavent.engine

import dev.clavent.mcp.McpHttpServer
import dev.clavent.mcp.McpRequestHandler
import dev.clavent.mcp.PhoneMcpEndpoint
import dev.clavent.mcp.PhoneMcpWait
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * ADR-0072 (extending ADR-0065/F2): with no fixed port, the port the engine is handed must be the
 * one this server actually bound in this run — recorded in the port file, HMAC-probed, and rendered
 * into the app-layer patch — never a predictable constant a squatter could wait on.
 */
class PhoneMcpPortConfigTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun `the engine config receives the actually bound ephemeral port`() {
        val server = McpHttpServer(McpRequestHandler { null }, { "secret" })
        try {
            assertTrue(server.start())
            val bound = server.boundPort
            assertTrue("bound port was $bound", bound != null && bound != 8765)
            val portFile = File(tmp.newFolder("files"), PhoneMcpEndpoint.FILE_NAME)
            PhoneMcpEndpoint.writePort(portFile, bound!!)
            val verified =
                PhoneMcpWait.awaitVerified(
                    readPort = { PhoneMcpEndpoint.readPort(portFile) },
                    probe = { PhoneMcpEndpoint.probe(it, "secret") },
                    attempts = 20,
                    delayMs = 100,
                    sleep = { Thread.sleep(it) },
                )
            assertEquals(bound, verified)
            assertFalse(PhoneMcpEndpoint.probe(bound, "wrong"))
            val patch = AppLayerPatch.render(emptyList(), PhoneMcpEndpoint.urlFor(verified!!))
            assertTrue(patch.contains(PhoneMcpEndpoint.urlFor(bound)))
            assertFalse("the patch must not name the fixed legacy port: $patch", patch.contains(":8765/"))
            assertFalse("the patch carries no secret: $patch", patch.contains("secret"))
        } finally {
            server.stop()
        }
    }
}
