package dev.clavent.settings

import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.goals.FreeKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0106: every choice about goals is a setting that counts at once and survives a restart. */
class GoalPrefsTest {
    private val stored = FuturesSettingsTest.FakePrefs()
    private val s = GoalPrefs(stored)

    @Test
    fun `the starting values are the ones the user agreed to`() {
        assertTrue(s.menu.value)
        assertFalse(s.healthNumbers.value)
        assertEquals(FreeKind.entries.toSet(), s.free.value)
    }

    @Test
    fun `a change is there at once and after a restart`() {
        s.setMenu(false)
        s.setHealthNumbers(true)
        s.setFree(FreeKind.CALENDAR, false)
        for (x in listOf(s, GoalPrefs(stored))) {
            assertFalse(x.menu.value)
            assertTrue(x.healthNumbers.value)
            assertEquals(FreeKind.entries.toSet() - FreeKind.CALENDAR, x.free.value)
        }
    }

    @Test
    fun `nothing free stays nothing free`() {
        FreeKind.entries.forEach { s.setFree(it, false) }
        assertEquals(emptySet<FreeKind>(), GoalPrefs(stored).free.value)
    }
}
