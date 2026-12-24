package dev.clavent.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Report 2026-12-16 #3: the screen-control description said sending/paying/deleting "always asks;
 * banking apps are excluded", leaving unclear whether access is blocked or approval is skipped.
 * Real rule (PolicyEngine/Hardline): screen writes are blocked in banking/finance apps; other
 * send/pay/delete taps ask first. Access, block and ask are separate lines now.
 */
class PermissionDescriptionTest {
    private fun line(dir: String): String =
        File("src/main/res/$dir/strings.xml").readText().lines().first { it.contains("name=\"a11y_description\"") }

    @Test fun `the description has separate access, block and ask lines in both languages`() {
        listOf("values", "values-tr").forEach { dir ->
            val text = line(dir)
            assertTrue("$dir is one line: $text", text.contains("\\n"))
            assertTrue("$dir keeps the banking block", text.contains("bank", ignoreCase = true))
        }
        val en = line("values")
        val tr = line("values-tr")
        // Block line: control is off in banking/finance apps (not merely "excluded" from asking).
        assertTrue(en, en.contains("Blocked", ignoreCase = true))
        assertTrue(tr, tr.contains("Engelli"))
        // Ask line stays.
        assertTrue(en, en.contains("Asks first", ignoreCase = true))
        assertTrue(tr, tr.contains("sor", ignoreCase = true))
        // The old ambiguous endings are gone.
        assertFalse(en, en.contains("are excluded"))
        assertFalse(tr, tr.contains("hariç"))
    }
}
