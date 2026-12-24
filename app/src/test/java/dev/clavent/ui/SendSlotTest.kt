package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Orion report 2026-12-05: while a task ran the user could not send without stopping it. Gece tasarımı A (2026-12-06):
 * with a draft the main button is Send (the engine takes it at the next step); long press stops and sends; an empty box
 * keeps Stop.
 */
class SendSlotTest {
    @Test
    fun `idle shows send, a run shows stop, and a run with a draft shows send now`() {
        assertEquals(SendSlot.SEND, SendSlot.of(busy = false, hasDraft = true))
        assertEquals(SendSlot.SEND, SendSlot.of(busy = false, hasDraft = false))
        assertEquals(SendSlot.STOP, SendSlot.of(busy = true, hasDraft = false))
        assertEquals(SendSlot.STEER, SendSlot.of(busy = true, hasDraft = true))
    }
}
