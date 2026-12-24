package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GesturesTest {
    @Test fun `a drag holds first, then moves, with sane bounds`() {
        val p = Gestures.drag(holdMs = null, moveMs = null)
        assertEquals(600L, p.holdMs)
        assertEquals(500L, p.moveMs)
        val q = Gestures.drag(holdMs = 50, moveMs = 99_999)
        assertEquals(300L, q.holdMs)
        assertEquals(5_000L, q.moveMs)
    }

    @Test fun `pinch out spreads two fingers from the centre and stays on screen`() {
        val (a, b) = Gestures.pinch(cx = 540, cy = 1200, zoomIn = true, width = 1080, height = 2400)
        assertTrue("fingers start close", kotlin.math.abs(a.x1 - b.x1) < kotlin.math.abs(a.x2 - b.x2))
        listOf(a, b).forEach { s ->
            listOf(s.x1, s.x2).forEach { assertTrue(it in 0f..1079f) }
            assertEquals(1200f, s.y1)
        }
    }

    @Test fun `pinch in brings the fingers together and is clamped at the edge`() {
        val (a, b) = Gestures.pinch(cx = 20, cy = 100, zoomIn = false, width = 1080, height = 2400)
        assertTrue("fingers end close", kotlin.math.abs(a.x1 - b.x1) > kotlin.math.abs(a.x2 - b.x2))
        listOf(a, b).forEach { s -> listOf(s.x1, s.x2).forEach { assertTrue(it >= 0f) } }
    }
}
