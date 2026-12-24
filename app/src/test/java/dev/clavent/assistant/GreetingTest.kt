package dev.clavent.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class GreetingTest {
    @Test fun dayPart_boundaries() {
        assertEquals(DayPart.NIGHT, dayPart(4))
        assertEquals(DayPart.MORNING, dayPart(5))
        assertEquals(DayPart.MORNING, dayPart(11))
        assertEquals(DayPart.AFTERNOON, dayPart(12))
        assertEquals(DayPart.AFTERNOON, dayPart(17))
        assertEquals(DayPart.EVENING, dayPart(18))
        assertEquals(DayPart.EVENING, dayPart(21))
        assertEquals(DayPart.NIGHT, dayPart(22))
        assertEquals(DayPart.NIGHT, dayPart(0))
    }
}
