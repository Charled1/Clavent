package dev.clavent.memory

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Öğrenen hafıza hız sınırı: her 4 nitelikli turdan biri, eşzamanlı çıkarım yokken. */
class ExtractionGateTest {
    @Test fun `every fourth qualifying turn may extract`() {
        val gate = ExtractionGate()

        assertFalse(gate.tryEnter())
        assertFalse(gate.tryEnter())
        assertFalse(gate.tryEnter())
        assertTrue(gate.tryEnter())
    }

    @Test fun `a due turn while one is running waits for the next due turn`() {
        val gate = ExtractionGate()
        repeat(3) { assertFalse(gate.tryEnter()) }
        assertTrue(gate.tryEnter())

        repeat(3) { assertFalse(gate.tryEnter()) }
        assertFalse("still in flight", gate.tryEnter())

        gate.exit()
        repeat(3) { assertFalse(gate.tryEnter()) }
        assertTrue(gate.tryEnter())
    }

    @Test fun `exit without entering is harmless`() {
        val gate = ExtractionGate()

        gate.exit()

        assertFalse(gate.tryEnter())
    }
}
