package dev.clavent.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class CardPartsTest {
    @Test fun `a slider value snaps to the nearest stop counted from the start of its range`() {
        assertEquals(10, snapToStep(11.2f, 5..60, 5))
        assertEquals(15, snapToStep(12.6f, 5..60, 5))
        assertEquals(7, snapToStep(6.6f, 2..50, 5))
    }

    @Test fun `a slider value never leaves its range`() {
        assertEquals(2, snapToStep(-3f, 2..10, 1))
        assertEquals(10, snapToStep(40f, 2..10, 1))
        // 1, 5, 9: the end of the range is not a stop, but the thumb can still not pass it.
        assertEquals(9, snapToStep(10f, 1..10, 4))
    }
}
