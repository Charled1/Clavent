package dev.clavent.ui.welcome

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WakingTest {
    @Test fun `it sleeps, stirs, dozes off again and then wakes`() {
        assertEquals("the system opened the app with an awake face", 1f, Waking.eyes(0), 0.01f)
        assertEquals(0f, Waking.eyes(800), 0.01f)
        assertTrue(Waking.eyes(1_300) > 0.5f)
        assertTrue(Waking.eyes(1_700) < 0.05f)
        assertEquals(1f, Waking.eyes(2_200), 0.01f)
    }

    @Test fun `light and words come only once it is awake`() {
        assertTrue(Waking.light(1_300) < 0.4f)
        assertEquals(0f, Waking.day(1_700), 0.01f)
        assertEquals(0f, Waking.words(2_200), 0.01f)
        assertEquals(0f, Waking.flap(1_700), 0.01f)
    }

    @Test fun `at its end everything stands as it stays`() {
        val end = Waking.TOTAL_MS
        assertEquals(1f, Waking.eyes(end), 0.01f)
        assertEquals(1f, Waking.light(end), 0.01f)
        assertEquals(1f, Waking.day(end), 0.01f)
        assertEquals(1f, Waking.words(end), 0.01f)
        assertEquals(0f, Waking.flap(end), 0.01f)
    }
}
