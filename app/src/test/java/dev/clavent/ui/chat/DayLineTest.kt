package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** The day's money sentence tells "left" from "over", whichever minus sign the amount came with. */
class DayLineTest {
    @Test fun bothMinusSignsShowOverspending() {
        for (negative in listOf("-957,61", "−957,61")) {
            assertEquals(dev.clavent.R.string.cl_exceeded to "957,61", DayLine.budgetPart(negative))
        }
        assertEquals(dev.clavent.R.string.day_budget to "0", DayLine.budgetPart("0"))
    }
}
