package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * TaskRunner started without KeepAliveService (e.g. from AlarmReceiver) must ask for the
 * connector wiring instead of silently dropping triggers.
 */
class ConnectorWiringTest {
    private class FakeEngine

    @Test fun `unwired start requests wiring once and a dropped trigger is logged once`() {
        var requests = 0
        val logs = mutableListOf<String>()
        val gate = ConnectorWiringGate({ requests++ }, { logs += it })

        assertNull(gate.ensure(null))
        assertEquals(1, requests)

        // Further triggers in the same unwired episode do not re-request or re-log.
        assertNull(gate.trigger(null, "tick"))
        assertNull(gate.trigger(null, "notification"))
        assertEquals(1, requests)
        assertEquals(1, logs.size)
        assertTrue(logs.single().contains("tick dropped"))
    }

    @Test fun `wired engine passes through and resets the episode`() {
        var requests = 0
        val logs = mutableListOf<String>()
        val gate = ConnectorWiringGate({ requests++ }, { logs += it })
        val engine = FakeEngine()

        assertNull(gate.trigger(null, "tick"))
        assertSame(engine, gate.trigger(engine, "tick"))
        assertEquals(1, requests)

        // A later unwired episode (service died) asks and logs again.
        assertNull(gate.trigger(null, "tick"))
        assertEquals(2, requests)
        assertEquals(2, logs.size)
    }

    @Test fun `a failed wiring request is logged once but retried on the next trigger`() {
        var attempts = 0
        val logs = mutableListOf<String>()
        val gate =
            ConnectorWiringGate(
                {
                    attempts++
                    if (attempts == 1) error("background start refused")
                },
                { logs += it },
            )

        assertNull(gate.ensure(null))
        assertEquals(1, attempts)
        assertNull(gate.trigger(null, "tick"))
        assertEquals(2, attempts)
        // One failure line + one drop line, then silence while unwired.
        assertNull(gate.trigger(null, "notification"))
        assertEquals(2, attempts)
        assertEquals(2, logs.size)
        assertTrue(logs[0].contains("request failed"))
        assertTrue(logs[1].contains("tick dropped"))
    }
}
