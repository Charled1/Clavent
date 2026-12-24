package dev.clavent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Step-3 recovery: a toolless engine generation is restarted at the next idle point once F2 verifies. */
class PhoneMcpRecoveryTest {
    @Test fun `restart only a toolless generation, only at idle, only once the endpoint verifies`() {
        assertTrue(
            PhoneMcpRecovery.shouldRestartAtIdle(
                startedWithoutPhoneTools = true,
                busy = false,
            ) { true },
        )
        assertFalse(
            PhoneMcpRecovery.shouldRestartAtIdle(
                startedWithoutPhoneTools = true,
                busy = false,
            ) { false },
        )
        assertFalse(
            PhoneMcpRecovery.shouldRestartAtIdle(
                startedWithoutPhoneTools = true,
                busy = true,
            ) { true },
        )
        assertFalse(
            PhoneMcpRecovery.shouldRestartAtIdle(
                startedWithoutPhoneTools = false,
                busy = false,
            ) { true },
        )
    }

    @Test fun `the endpoint is not probed while busy or when the generation already has phone tools`() {
        var probes = 0
        val probe: () -> Boolean = {
            probes++
            true
        }
        PhoneMcpRecovery.shouldRestartAtIdle(
            startedWithoutPhoneTools = true,
            busy = true,
            endpointVerifiedNow = probe,
        )
        PhoneMcpRecovery.shouldRestartAtIdle(
            startedWithoutPhoneTools = false,
            busy = false,
            endpointVerifiedNow = probe,
        )
        assertEquals(0, probes)
    }

    @Test fun `the endpoint is probed exactly once for a toolless idle generation`() {
        var probes = 0
        val restart =
            PhoneMcpRecovery.shouldRestartAtIdle(
                startedWithoutPhoneTools = true,
                busy = false,
            ) {
                probes++
                true
            }
        assertTrue(restart)
        assertEquals(1, probes)
    }
}
