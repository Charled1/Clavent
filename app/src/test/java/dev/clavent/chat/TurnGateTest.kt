package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * G1/D1: one chat run's busy state is owned by a single gate with per-turn identity —
 * a late completion of an older turn must never clear the busy state of a newer one.
 */
class TurnGateTest {
    @Test fun `begin assigns fresh ids and tracks only the current turn`() {
        val gate = TurnGate()
        assertFalse(gate.isActive())
        val first = gate.begin()
        assertTrue(gate.isActive())
        assertTrue(gate.isCurrent(first))
        val second = gate.begin()
        assertFalse(gate.isCurrent(first))
        assertTrue(gate.isCurrent(second))
        assertTrue(second > first)
    }

    @Test fun `finishing a stale turn does not clear the active turn`() {
        val gate = TurnGate()
        val first = gate.begin()
        val second = gate.begin()
        assertFalse(gate.finish(first))
        assertTrue(gate.isActive())
        assertTrue(gate.isCurrent(second))
        assertTrue(gate.finish(second))
        assertFalse(gate.isActive())
    }

    @Test fun `stop marks the current turn and its late completion finishes it first`() {
        val gate = TurnGate()
        val first = gate.begin()
        assertEquals(first, gate.stopCurrent())
        assertFalse(gate.isActive())
        assertTrue(gate.wasStopped(first))
        val second = gate.begin()
        // The stopped turn's late Done arrives while turn two runs: it completes turn one
        // and leaves turn two active.
        assertEquals(first, gate.completeFromEvent())
        assertTrue(gate.isActive())
        assertTrue(gate.isCurrent(second))
        assertEquals(second, gate.completeFromEvent())
        assertFalse(gate.isActive())
    }

    @Test fun `stop with no active turn is a no-op`() {
        val gate = TurnGate()
        assertNull(gate.stopCurrent())
        assertNull(gate.completeFromEvent())
        assertFalse(gate.isActive())
    }

    @Test fun `close forgets every turn`() {
        val gate = TurnGate()
        val first = gate.begin()
        gate.stopCurrent()
        gate.begin()
        gate.close()
        assertFalse(gate.isActive())
        assertFalse(gate.wasStopped(first))
        assertNull(gate.completeFromEvent())
    }
}
