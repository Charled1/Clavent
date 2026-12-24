package dev.clavent.tools.screen

import dev.clavent.mcp.Effect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Orion t7: the accessibility Back did nothing on Orion's own sub-screens; a real key event (input keyevent 4) worked. */
class KeyFallbackTest {
    @Test fun `back that changed nothing is sent again as a key event when Shizuku is ready`() {
        assertEquals(4, KeyFallback.retryCode("back", Effect.NO_CHANGE, shizukuReady = true))
    }

    @Test fun `no retry when the back worked, without Shizuku, or for other keys`() {
        assertNull(KeyFallback.retryCode("back", Effect.CHANGED, true))
        assertNull(KeyFallback.retryCode("back", Effect.SWITCHED_APP, true))
        assertNull(KeyFallback.retryCode("back", Effect.NO_CHANGE, false))
        assertNull(KeyFallback.retryCode("lock_screen", Effect.NO_CHANGE, true))
    }

    @Test fun `home and recents also fall back`() {
        assertEquals(3, KeyFallback.retryCode("home", Effect.NO_CHANGE, true))
        assertEquals(187, KeyFallback.retryCode("recents", Effect.NO_CHANGE, true))
    }

    @Test fun `a back that showed up late is not sent a second time (Orion t10 A2)`() {
        assertNull(KeyFallback.retryCode("back", Effect.NO_CHANGE, shizukuReady = true, changedLate = true))
        assertEquals(4, KeyFallback.retryCode("back", Effect.NO_CHANGE, shizukuReady = true, changedLate = false))
    }
}
