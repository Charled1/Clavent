package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tasarım 5 · tur: four tips in order (composer, drawer, approval, pause/stop); the last one ends the tour. */
class AppTourTest {
    @Test fun fourTipsInTheChosenOrder() {
        assertEquals(listOf(AppTour.Tip.WRITE, AppTour.Tip.DRAWER, AppTour.Tip.APPROVAL, AppTour.Tip.STOP), AppTour.Tip.entries)
    }

    @Test fun nextWalksOnAndTheLastTipEndsIt() {
        assertEquals(1, AppTour.next(0))
        assertEquals(3, AppTour.next(2))
        assertNull(AppTour.next(3))
    }

    @Test fun theTourWaitsForAnEmptyChat() {
        assertTrue(AppTour.show(tourDone = false, chatEmpty = true))
        assertFalse(AppTour.show(tourDone = true, chatEmpty = true))
        assertFalse(AppTour.show(tourDone = false, chatEmpty = false))
    }
}
