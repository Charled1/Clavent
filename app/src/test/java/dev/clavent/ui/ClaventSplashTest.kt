package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** Tasarım 5 · açılış: the Clavent belt plays on a cold start, once a day (user ruling), never with animations off. */
class ClaventSplashTest {
    private val today = LocalDate.of(2026, 12, 7)

    @Test fun firstColdStartOfTheDayPlays() {
        assertTrue(ClaventSplash.shouldShow(last = null, today = today, coldStart = true, animationsOff = false))
        assertTrue(ClaventSplash.shouldShow(last = today.minusDays(1), today = today, coldStart = true, animationsOff = false))
    }

    @Test fun notTwiceADayNotOnAWarmStartNotWithAnimationsOff() {
        assertFalse(ClaventSplash.shouldShow(last = today, today = today, coldStart = true, animationsOff = false))
        assertFalse(ClaventSplash.shouldShow(last = null, today = today, coldStart = false, animationsOff = false))
        assertFalse(ClaventSplash.shouldShow(last = null, today = today, coldStart = true, animationsOff = true))
    }

    @Test fun starsLightInTurnThenTheNameAppears() {
        assertEquals(listOf(0f, 0f, 0f), ClaventSplash.stars(0))
        assertEquals(1f, ClaventSplash.stars(170)[0], 0.01f)
        assertEquals(0f, ClaventSplash.stars(170)[2], 0.01f)
        assertEquals(listOf(1f, 1f, 1f), ClaventSplash.stars(500))
        assertEquals(0f, ClaventSplash.name(500), 0.01f)
        assertEquals(1f, ClaventSplash.name(750), 0.01f)
        assertEquals(1f, ClaventSplash.veil(700), 0.01f)
        assertEquals(0f, ClaventSplash.veil(900), 0.01f)
        assertTrue(ClaventSplash.TOTAL_MS <= 900)
    }
}
