package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTouchTest {
    @Test fun aTapStaysOnItsOwnDisplayAndExpires() {
        val touch = LiveTouch.fromPixels(4, 300, 400, 600, 1600, 100L)!!
        assertEquals(0.5f, touch.x, 0f)
        assertEquals(0.25f, touch.y, 0f)
        assertTrue(touch.visibleOn(4, 100L))
        assertFalse(touch.visibleOn(0, 100L))
        assertFalse(touch.visibleOn(null, 100L))
        assertFalse(touch.visibleOn(4, 99L))
        assertFalse(touch.visibleOn(4, 100L + LiveTouch.DURATION))
    }

    @Test fun invalidFramesNeverProduceMarkers() {
        assertNull(LiveTouch.fromPixels(1, 0, 0, 0, 1, 0))
        assertNull(LiveTouch.fromPixels(1, 20, 0, 20, 40, 0))
        assertNull(LiveTouch.fromPixels(1, 1, -1, 20, 40, 0))
        assertNull(LiveTouch.fromPixels(-1, 0, 0, 1, 1, 0))
    }
}
