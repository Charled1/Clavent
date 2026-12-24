package dev.clavent.health

import org.junit.Assert.assertEquals
import org.junit.Test

/** ADR-0045 slice 5: the mind tab's 4-4-6 breathing (in 4 s, hold 4 s, out 6 s). */
class BreathCycleTest {
    @Test
    fun `phases follow four, four and six seconds and repeat`() {
        assertEquals(BreathCycle.Phase.IN to 0f, BreathCycle.at(0))
        assertEquals(BreathCycle.Phase.IN to 0.5f, BreathCycle.at(2_000))
        assertEquals(BreathCycle.Phase.HOLD to 0f, BreathCycle.at(4_000))
        assertEquals(BreathCycle.Phase.OUT to 0.5f, BreathCycle.at(11_000))
        assertEquals(BreathCycle.Phase.IN to 0f, BreathCycle.at(14_000))
        assertEquals(14_000L, BreathCycle.CYCLE_MS)
    }

    @Test
    fun `the circle grows in, stays, and shrinks out`() {
        assertEquals(0f, BreathCycle.size(0))
        assertEquals(1f, BreathCycle.size(4_000))
        assertEquals(1f, BreathCycle.size(7_999))
        assertEquals(0.5f, BreathCycle.size(11_000))
    }
}
