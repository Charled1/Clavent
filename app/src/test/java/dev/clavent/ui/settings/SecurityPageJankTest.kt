package dev.clavent.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * User 2026-11-29: Settings › Security stutters on open. Listing every launchable app (labels included) ran on the main
 * thread while composing; it now loads on IO and the rows appear when ready.
 */
class SecurityPageJankTest {
    private fun body(
        file: String,
        from: String,
        to: String,
    ) = File("src/main/java/dev/clavent/$file").readText().substringAfter(from).substringBefore(to)

    @Test
    fun finance_exemptions_list_apps_off_the_main_thread() {
        val b = body("ui/settings/SecurityExtras.kt", "internal fun FinanceExemptions(", "\n}\n")
        assertFalse(Regex("""remember \{\s*dev\.clavent\.tools\.apps\.InstalledApps""").containsMatchIn(b))
        assertTrue(b.contains("produceState"))
        assertTrue(b.contains("Dispatchers.IO"))
    }

    @Test
    fun the_vault_picker_lists_apps_off_the_main_thread() {
        assertFalse(body("ui/settings/UnlockVaultSection.kt", "if (picking) {", "editing?.let").contains("launchable()"))
        val b = body("ui/FormPage.kt", "internal fun AppPickPage(", "\n}\n")
        assertTrue(b.contains("produceState"))
        assertTrue(b.contains("Dispatchers.IO"))
    }
}
