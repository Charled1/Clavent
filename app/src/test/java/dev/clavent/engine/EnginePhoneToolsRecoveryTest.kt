package dev.clavent.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * F2 recovery wiring (the decision itself is unit tested in :mcp's PhoneMcpRecoveryTest): the exact
 * toolless outcome of a start must travel EngineLaunch -> EngineService bundle -> EngineConnection,
 * and the idle loop must act on it only through PhoneMcpRecovery's busy-gated decision.
 */
class EnginePhoneToolsRecoveryTest {
    @Test fun `the verified outcome travels from launch to the connection`() {
        val launch = File("../engine/src/main/java/dev/clavent/engine/EngineLaunch.kt").readText()
        assertTrue(launch.contains("phoneMcpVerified = verifiedPort != null"))
        val service = File("src/main/java/dev/clavent/engine/EngineService.kt").readText()
        assertTrue(service.contains("putBoolean(KEY_PHONE_TOOLS, prepared.phoneMcpVerified)"))
        val connection = File("src/main/java/dev/clavent/engine/EngineConnection.kt").readText()
        assertTrue(connection.contains("!bundle.getBoolean(EngineService.KEY_PHONE_TOOLS)"))
    }

    @Test fun `the idle loop restarts a toolless generation only through the recovery decision`() {
        val connection = File("src/main/java/dev/clavent/engine/EngineConnection.kt").readText()
        assertTrue(connection.contains("PhoneMcpRecovery.shouldRestartAtIdle("))
        assertTrue(connection.contains("startedWithoutPhoneTools"))
        assertTrue(connection.contains("PhoneMcpEndpoint.probe(port, TokenStore.get(context))"))
        // No second, probe-free grant: the connection never hands the engine a phone URL or token.
        assertFalse(connection.contains("PhoneMcpEndpoint.urlFor"))
    }
}
