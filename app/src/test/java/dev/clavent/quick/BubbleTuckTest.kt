package dev.clavent.quick

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleTuckTest {
    @Test fun tucks_only_when_fully_idle() {
        assertTrue(mayTuck(sideOpen = false, busy = false, touching = false, snapping = false))
        assertFalse(mayTuck(sideOpen = false, busy = false, touching = true, snapping = false))
        assertFalse(mayTuck(sideOpen = false, busy = false, touching = false, snapping = true))
        assertFalse(mayTuck(sideOpen = true, busy = false, touching = false, snapping = false))
        assertFalse(mayTuck(sideOpen = false, busy = true, touching = false, snapping = false))
    }
}
