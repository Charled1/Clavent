package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The three accessibility states: off, bound, and enabled-but-suspended by another tool. */
class AccessibilityStateTest {
    @Test
    fun `bound wins, then the system setting, then off`() {
        assertEquals(AccessibilityState.BOUND, accessibilityState(enabledInSettings = true, bound = true))
        assertEquals(AccessibilityState.BOUND, accessibilityState(enabledInSettings = false, bound = true))
        assertEquals(AccessibilityState.ENABLED_NOT_BOUND, accessibilityState(enabledInSettings = true, bound = false))
        assertEquals(AccessibilityState.OFF, accessibilityState(enabledInSettings = false, bound = false))
    }

    @Test
    fun `the enabled-services setting is matched in short and full form`() {
        val pkg = "dev.clavent"
        val cls = "dev.clavent.tools.screen.PhoneAccessibilityService"
        assertTrue(enabledServiceSettingContains("$pkg/.tools.screen.PhoneAccessibilityService", pkg, cls))
        assertTrue(enabledServiceSettingContains("$pkg/$cls", pkg, cls))
        val listed = "com.other/.Other:$pkg/.tools.screen.PhoneAccessibilityService"
        assertTrue(enabledServiceSettingContains(listed, pkg, cls))
        assertFalse(enabledServiceSettingContains("com.other/.Other", pkg, cls))
        assertFalse(enabledServiceSettingContains("", pkg, cls))
        assertFalse(enabledServiceSettingContains(null, pkg, cls))
    }

    @Test
    fun `suspended says another tool suspended it and does not ask to turn it on`() {
        val suspended = unavailableTextFor(AccessibilityState.ENABLED_NOT_BOUND)
        assertTrue(suspended.contains("temporarily suspended"))
        assertTrue(suspended.contains("reconnects by itself"))
        assertFalse(suspended.contains("Ask the user to enable"))
        assertEquals(A11Y_OFF_HINT, unavailableTextFor(AccessibilityState.OFF))
    }

    /** Android 11 and 12: the event names only its window (a tablet crashed on the missing call, 2026-12-26). */
    @Test
    fun `a window tells its display, and one that is gone counts as the user's screen`() {
        val windows = mapOf(0 to listOf(11, 12), 7 to listOf(31))
        assertEquals(0, displayOfWindow(12, windows))
        assertEquals(7, displayOfWindow(31, windows))
        assertEquals(0, displayOfWindow(99, windows))
        assertEquals(0, displayOfWindow(31, emptyMap()))
    }
}
