package dev.clavent.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class NumberEntryTest {
    @Test fun aTypedNumberLandsOnAStopOfTheSlider() {
        assertEquals(40, typedNumber(" 40 ", 5..100, 1))
        assertEquals("the nearest stop", 50, typedNumber("48", 0..200, 25))
        assertEquals(0, typedNumber("0", 0..10, 1))
    }

    @Test fun whatTheSliderCannotReachIsNotTaken() {
        listOf("", "abc", "4,5", "101", "4", "-1", "99999999999").forEach { assertNull(it, typedNumber(it, 5..100, 1)) }
    }
}
