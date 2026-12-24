package dev.clavent.tools.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IdleWatchTest {
    @Test fun `a screen that stays the same long enough is idle`() {
        val w = IdleWatch(stableMs = 600)
        assertFalse(w.feed(fingerprint = 1, useful = true, now = 0))
        assertFalse(w.feed(1, true, 300))
        assertTrue(w.feed(1, true, 600))
    }

    @Test fun `a change restarts the wait`() {
        val w = IdleWatch(stableMs = 600)
        w.feed(1, true, 0)
        assertFalse(w.feed(2, true, 500))
        assertFalse(w.feed(2, true, 900))
        assertTrue(w.feed(2, true, 1100))
    }

    @Test fun `an empty or unreadable screen is never idle`() {
        val w = IdleWatch(stableMs = 600)
        w.feed(7, false, 0)
        assertFalse(w.feed(7, false, 5_000))
    }
}
