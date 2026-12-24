package dev.clavent.tools.media

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaLogicTest {
    @Test fun pageRangesAreOneBasedAndCapped() {
        assertEquals(0..2, pageRange(null, 10))
        assertEquals(1..3, pageRange("2-4", 10))
        assertEquals(4..4, pageRange("5", 10))
        assertEquals(7..9, pageRange("8-20", 10))
        assertEquals(0..4, pageRange("1-50", 100))
        assertNull(pageRange("12", 10))
        assertNull(pageRange("x", 10))
    }
}
