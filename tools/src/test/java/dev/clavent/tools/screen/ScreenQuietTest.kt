package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Test

/** ADR-0097: the wait after an action ends exactly when the quiet window does, not at the next poll. */
class ScreenQuietTest {
    private fun wait(
        now: Long,
        last: Long,
        quiet: Long = 450,
        max: Long = 3_000,
    ) = ScreenQuiet.wait(now = now, startedAt = 1_000, lastEventAt = last, quietMs = quiet, maxMs = max)

    @Test fun `sleeps only for what is left of the quiet window`() {
        assertEquals(450, wait(now = 1_200, last = 1_200))
        assertEquals(30, wait(now = 1_620, last = 1_200))
        assertEquals(0, wait(now = 1_650, last = 1_200))
    }

    @Test fun `a screen that never rests is read at the limit`() {
        assertEquals(50, wait(now = 3_950, last = 3_940))
        assertEquals(0, wait(now = 4_000, last = 3_999))
    }

    @Test fun onlyTheAppBeingWorkedOnKeepsTheWaitRunning() {
        fun counts(
            pkg: String?,
            window: Boolean = false,
            news: Boolean = false,
            ownInFront: Boolean = false,
        ) = ScreenQuiet.counts(ScreenQuiet.Event(pkg, window, news), "dev.clavent", ownInFront)
        assertEquals(true, counts("com.example"))
        assertEquals(false, counts("com.android.systemui"))
        assertEquals(false, counts("dev.clavent"))
        assertEquals(true, counts("dev.clavent", ownInFront = true))
        assertEquals("the shade opens", true, counts("com.android.systemui", window = true))
        assertEquals(true, counts(null, window = true))
        assertEquals("a notification arrives", false, counts("com.example", news = true))
    }
}
