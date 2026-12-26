package dev.clavent.ui.chat

import dev.clavent.ui.chat.AppTour.Stop
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppTourTest {
    @Test fun `it ends at the settings, which stand in the menu`() {
        assertEquals(listOf(Stop.WRITE, Stop.TALK, Stop.ADD, Stop.TODAY, Stop.APPROVAL, Stop.STOP, Stop.MENU, Stop.SETTINGS), Stop.entries)
        assertEquals(1, AppTour.next(0))
        assertNull(AppTour.next(Stop.SETTINGS.ordinal))
    }

    @Test fun `the menu carries the tour in and back out`() {
        assertEquals(Stop.SETTINGS.ordinal, AppTour.withMenu(Stop.MENU.ordinal, menuOpen = true))
        assertEquals(Stop.MENU.ordinal, AppTour.withMenu(Stop.SETTINGS.ordinal, menuOpen = false))
        assertEquals(Stop.WRITE.ordinal, AppTour.withMenu(Stop.WRITE.ordinal, menuOpen = false))
    }

    @Test fun `a tap that would open the keyboard, the microphone or nothing is only shown`() {
        assertEquals(listOf(Stop.ADD, Stop.TODAY, Stop.MENU, Stop.SETTINGS), Stop.entries.filter { it.real })
    }

    @Test fun `it runs once, on the empty home`() {
        assertTrue(AppTour.show(tourDone = false, chatEmpty = true))
        assertFalse(AppTour.show(tourDone = true, chatEmpty = true))
        assertFalse(AppTour.show(tourDone = false, chatEmpty = false))
    }
}
