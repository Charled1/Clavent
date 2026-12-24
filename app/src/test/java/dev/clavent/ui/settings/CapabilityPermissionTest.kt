package dev.clavent.ui.settings

import dev.clavent.R
import dev.clavent.tools.screen.AccessibilityState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * B.11a (emulator audit 6.6): "Screen control" showed on while neither accessibility nor Shizuku was there, so the
 * switch promised a capability the phone did not give. An enabled group whose permission is missing says so.
 * Enabled-but-unbound accessibility (suspended by another tool) gets its own note, with no fix button.
 */
class CapabilityPermissionTest {
    @Test
    fun `screen control needs accessibility or Shizuku`() {
        val off = AccessibilityState.OFF
        val bound = AccessibilityState.BOUND
        assertEquals(
            R.string.grp_missing_screen,
            capabilityMissing("screen", true, off, shizuku = false, listener = true),
        )
        assertNull(capabilityMissing("screen", true, bound, shizuku = false, listener = false))
        assertNull(capabilityMissing("screen", true, off, shizuku = true, listener = false))
    }

    @Test
    fun `suspended accessibility is its own note unless Shizuku covers the screen`() {
        val suspended = AccessibilityState.ENABLED_NOT_BOUND
        assertEquals(
            R.string.a11y_suspended,
            capabilityMissing("screen", true, suspended, shizuku = false, listener = true),
        )
        assertNull(capabilityMissing("screen", true, suspended, shizuku = true, listener = false))
    }

    @Test
    fun `notifications need the listener`() {
        val off = AccessibilityState.OFF
        assertEquals(
            R.string.grp_missing_notify,
            capabilityMissing("notify", true, off, shizuku = true, listener = false),
        )
        assertNull(capabilityMissing("notify", true, off, shizuku = false, listener = true))
    }

    @Test
    fun `a switched off group or one without a permission says nothing`() {
        val off = AccessibilityState.OFF
        assertNull(capabilityMissing("screen", false, off, shizuku = false, listener = false))
        assertNull(capabilityMissing("memory", true, off, shizuku = false, listener = false))
    }

    @Test
    fun `the notes exist in both languages`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir/strings_settings.xml").readText()
            val notes = listOf("grp_missing_screen", "grp_missing_notify", "grp_fix", "a11y_suspended")
            notes.forEach { assertTrue("$dir $it", xml.contains("name=\"$it\"")) }
        }
    }
}
