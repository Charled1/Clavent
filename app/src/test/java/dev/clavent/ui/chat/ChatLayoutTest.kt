package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Bug 2026-11-26 (knowledge/claude-phone.md): with an app on the background screen and the keyboard open, the
 * strip and the live preview took the height the composer needed; the send button and then the field went off
 * screen. While the user types, the preview and the strip's open panel give way.
 */
class ChatLayoutTest {
    @Test fun `the live preview shows while an app works in the background and nobody types`() =
        assertTrue(ChatLayout.showLivePeek(occupied = true, displayId = 7, imeVisible = false))

    @Test fun `the live preview hides while the keyboard is open`() =
        assertFalse(ChatLayout.showLivePeek(occupied = true, displayId = 7, imeVisible = true))

    @Test fun `no preview without an app on the background display`() {
        assertFalse(ChatLayout.showLivePeek(occupied = false, displayId = 7, imeVisible = false))
        assertFalse(ChatLayout.showLivePeek(occupied = true, displayId = null, imeVisible = false))
    }

    // User 2026-12-22: "we could not see the screen it works on". The window floats over the conversation and takes no
    // room from the composer, so unlike the bar it stays while the keyboard is open.
    @Test fun `the live window stays while the keyboard is open`() {
        assertTrue(ChatLayout.showLiveWindow(occupied = true, displayId = 7))
        assertFalse(ChatLayout.showLiveWindow(occupied = false, displayId = 7))
        assertFalse(ChatLayout.showLiveWindow(occupied = true, displayId = null))
    }

    @Test fun `the live window is large enough to follow and keeps the shape of a phone`() {
        val (width, height) = ChatLayout.liveWindowDp(roomDp = 700)
        assertEquals(148, width)
        assertEquals(264, height)
    }

    @Test fun `with little room the live window shrinks inside it`() {
        val (width, height) = ChatLayout.liveWindowDp(roomDp = 216)
        assertEquals(200, height)
        assertEquals(112, width)
    }

    @Test fun `the live window never gets too small to read`() =
        assertEquals(ChatLayout.LIVE_MIN_DP, ChatLayout.liveWindowDp(roomDp = 40).second)

    // 2026-12-06: approval, plan, job, background and subagent cards above the composer took the whole screen and the
    // conversation could not be reached. Together they get at most a share of the height and scroll inside it.
    @Test fun `the cards above the composer get at most 40 percent of the screen`() =
        org.junit.Assert.assertEquals(320, ChatLayout.trayMaxDp(screenDp = 800, imeVisible = false))

    @Test fun `an approval gets the room its question needs`() =
        org.junit.Assert.assertEquals(496, ChatLayout.trayMaxDp(screenDp = 800, imeVisible = false, asking = true))

    @Test fun `with the keyboard open the cards get less room`() =
        org.junit.Assert.assertEquals(160, ChatLayout.trayMaxDp(screenDp = 800, imeVisible = true))

    @Test fun `a very short screen still leaves room for one card`() =
        assertTrue(ChatLayout.trayMaxDp(screenDp = 300, imeVisible = true) >= ChatLayout.TRAY_MIN_DP)
}
