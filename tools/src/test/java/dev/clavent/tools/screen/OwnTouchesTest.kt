package dev.clavent.tools.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OwnTouchesTest {
    private var time = 10_000L
    private val touches = OwnTouches { time }

    @Test fun `a touch with no work of ours is the user's`() = assertFalse(touches.mayBeOurs())

    @Test fun `during a touch of ours and just after it nobody is blamed`() {
        touches.begin()
        time += 5_000
        assertTrue(touches.mayBeOurs())
        touches.end()
        time += OwnTouches.LATE_MS
        assertTrue(touches.mayBeOurs())
        time += 1
        assertFalse(touches.mayBeOurs())
    }

    @Test fun `overlapping touches end with the last one, also after a failure`() {
        touches.begin()
        runCatching { touches.during { error("x") } }
        time += 5_000
        assertTrue(touches.mayBeOurs())
        touches.end()
        time += 5_000
        assertFalse(touches.mayBeOurs())
    }
}
