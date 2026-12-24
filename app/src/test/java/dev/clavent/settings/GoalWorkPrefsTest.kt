package dev.clavent.settings

import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.goals.TurnLimits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GoalWorkPrefsTest {
    private val stored = FuturesSettingsTest.FakePrefs()
    private val s = GoalPrefs(stored)

    @Test
    fun `three turns a day, one for a goal, and questions stay under full approval`() {
        assertEquals(TurnLimits(3, 1), s.limits)
        assertTrue(s.askUnderFull.value)
    }

    @Test
    fun `the caps change at once, keep their range and survive a restart`() {
        s.setPerDay(99)
        s.setPerGoal(0)
        assertEquals(TurnLimits(6, 1), s.limits)
        s.setPerDay(0)
        s.setPerGoal(2)
        s.setAskUnderFull(false)
        for (x in listOf(s, GoalPrefs(stored))) {
            assertEquals(TurnLimits(0, 2), x.limits)
            assertFalse(x.askUnderFull.value)
        }
    }
}
