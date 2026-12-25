package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * One button (design 15, 2026-12-25): the microphone while nothing is written, the send arrow as soon as something is.
 * During a run the arrow adds the words to it (the engine takes them at the next step; a long press stops and sends).
 */
class SendSlotTest {
    @Test
    fun `an empty box offers the microphone, a draft the arrow, a draft during a run adds to it`() {
        assertEquals(SendSlot.MIC, SendSlot.of(busy = false, hasDraft = false))
        assertEquals(SendSlot.MIC, SendSlot.of(busy = true, hasDraft = false))
        assertEquals(SendSlot.SEND, SendSlot.of(busy = false, hasDraft = true))
        assertEquals(SendSlot.STEER, SendSlot.of(busy = true, hasDraft = true))
    }
}
