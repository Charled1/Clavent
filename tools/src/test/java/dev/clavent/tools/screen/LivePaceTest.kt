package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * User 2026-12-22: "we could not see the screen it works on". A series does several steps a second, while the live
 * preview drew a frame every 1.5 s and only a tap asked for one sooner.
 */
class LivePaceTest {
    @Test fun `a change is drawn at once when the last frame is old, after a moment for the app to paint`() =
        assertEquals(LivePace.PAINT_MS, LivePace.wait(sinceFrame = 5_000))

    @Test fun `a burst of changes is held to four frames a second`() {
        assertEquals(LivePace.GAP_MS, LivePace.wait(sinceFrame = 0))
        assertEquals(LivePace.GAP_MS - 100, LivePace.wait(sinceFrame = 100))
        assertTrue(1_000 / LivePace.GAP_MS >= 4)
    }

    @Test fun `a clock that went backwards never stops the preview`() =
        assertEquals(LivePace.GAP_MS, LivePace.wait(sinceFrame = -9_000))
}
