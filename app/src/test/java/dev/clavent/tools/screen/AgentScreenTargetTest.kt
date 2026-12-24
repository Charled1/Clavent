package dev.clavent.tools.screen

import android.view.Display
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * No background switch (user decision 2026-11-26): the screen tools follow where the app is. An app working on the
 * background display is read there; otherwise the user's own screen is read.
 */
class AgentScreenTargetTest {
    private val bg = 7

    @Test fun `an app on the background display is read there without any mode switch`() =
        assertEquals(bg, AgentScreen.targetDisplay(forceUser = false, userScreenTurn = false, occupied = true, displayId = bg))

    @Test fun `an empty background display means the user's screen`() =
        assertEquals(Display.DEFAULT_DISPLAY, AgentScreen.targetDisplay(false, false, occupied = false, displayId = bg))

    @Test fun `no background display means the user's screen`() =
        assertEquals(Display.DEFAULT_DISPLAY, AgentScreen.targetDisplay(false, false, occupied = true, displayId = null))

    @Test fun `a bubble turn or an explicit user-screen call reads the user's screen`() {
        assertEquals(Display.DEFAULT_DISPLAY, AgentScreen.targetDisplay(forceUser = true, userScreenTurn = false, occupied = true, displayId = bg))
        assertEquals(Display.DEFAULT_DISPLAY, AgentScreen.targetDisplay(forceUser = false, userScreenTurn = true, occupied = true, displayId = bg))
    }

    @Test fun `the status strip shows only while an app works in the background`() {
        assertTrue(AgentScreen.stripVisible(displayId = bg, occupied = true))
        assertFalse(AgentScreen.stripVisible(displayId = bg, occupied = false))
        assertFalse(AgentScreen.stripVisible(displayId = null, occupied = false))
    }
}
