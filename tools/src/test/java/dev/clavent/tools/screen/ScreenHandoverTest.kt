package dev.clavent.tools.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenHandoverTest {
    @Test fun staleTapsAndStaleReadsStayInvalidAfterReturningControl() {
        val gate = ScreenHandover()
        val owner = Any()
        val pending = gate.ticket()
        assertTrue(gate.permits(pending, owner, false))
        gate.take()
        assertFalse(gate.permits(pending, owner, false))
        assertFalse(gate.permits(gate.ticket(), owner, true))
        gate.resume()
        gate.observed(pending, owner)
        val next = gate.ticket()
        assertFalse(gate.permits(next, owner, false))
        assertTrue(gate.permits(next, owner, true))
        gate.observed(next, owner)
        assertTrue(gate.permits(next, owner, false))
        assertFalse(gate.permits(pending, owner, false))
        assertFalse(gate.permits(next, Any(), false))
    }
}
