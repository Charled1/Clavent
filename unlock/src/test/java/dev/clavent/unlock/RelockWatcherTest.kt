package dev.clavent.unlock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RelockWatcherTest {
    private var now = 100_000L
    private val w = RelockWatcher { now }

    @Test fun `locks after our unlock when nobody touched`() {
        w.unlockedByUs()
        now += 60_000
        assertEquals(Relock.LOCK, w.decide())
        assertFalse(w.ours)
    }

    @Test fun `user touch within 30s skips`() {
        w.unlockedByUs()
        now += 10_000
        w.userInput()
        now += 29_000
        assertEquals(Relock.USER_ACTIVE, w.decide())
        assertFalse(w.ours)
    }

    @Test fun `touch older than 30s locks`() {
        w.unlockedByUs()
        now += 10_000
        w.userInput()
        now += 31_000
        assertEquals(Relock.LOCK, w.decide())
    }

    @Test fun `events right after an agent action are not the user`() {
        w.unlockedByUs()
        now += 5_000
        w.agentAction()
        now += 1_500
        w.userInput()
        now += 5_000
        assertEquals(Relock.LOCK, w.decide())
        w.unlockedByUs()
        w.agentAction()
        now += 2_500
        w.userInput()
        assertEquals(Relock.USER_ACTIVE, w.decide())
    }

    @Test fun `events right after our unlock are not the user`() {
        w.unlockedByUs()
        now += 1_000
        w.userInput()
        now += 5_000
        assertEquals(Relock.LOCK, w.decide())
    }

    @Test fun `screen off clears ours`() {
        w.unlockedByUs()
        assertTrue(w.ours)
        w.screenOff()
        assertFalse(w.ours)
        assertEquals(Relock.NOT_OURS, w.decide())
    }

    @Test fun `not ours never locks`() {
        now += 60_000
        assertEquals(Relock.NOT_OURS, w.decide())
    }
}
