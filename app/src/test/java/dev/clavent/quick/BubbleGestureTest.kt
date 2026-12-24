package dev.clavent.quick

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BubbleGestureTest {
    @Test fun workingGlidesWithoutExtendingTheIdleClock() {
        assertEquals(bubbleGesture(BubbleMood.WORKING, 800, true), bubbleGesture(BubbleMood.WORKING, 4000, true))
        assertTrue(bubbleGesture(BubbleMood.WORKING, 800, true).lift < 0f)
        assertEquals(BubbleGesture(), bubbleGesture(BubbleMood.IDLE, 800, true))
        assertFalse(bubbleGesture(BubbleMood.WORKING, 800, true).continues)
    }

    @Test fun oneShotGesturesSettleAndRespectReducedMotion() {
        for (mood in BubbleMood.entries) assertEquals(BubbleGesture(), bubbleGesture(mood, 420, false))
        for (mood in listOf(BubbleMood.WAITING, BubbleMood.DONE)) {
            assertTrue(bubbleGesture(mood, 420, true).continues)
            assertEquals(BubbleGesture(), bubbleGesture(mood, 840, true))
            assertFalse(bubbleGesture(mood, 3000, true).continues)
        }
        assertTrue(bubbleGesture(BubbleMood.DONE, 420, true).lift < 0f)
    }
}
