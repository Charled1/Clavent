package dev.clavent.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E6: turning Proactive on goes through the consent sheet (spec 2026-11-28-proactive-consent-design, "Davranış" 2–5). */
class ProactiveConsentSheetTest {
    private val page = File("src/main/java/dev/clavent/ui/settings/ProactivePage.kt").readText()
    private val sheet = File("src/main/java/dev/clavent/ui/settings/ProactiveConsentSheet.kt").readText()

    @Test
    fun `the main toggle opens the sheet instead of switching on directly`() {
        assertFalse(page.contains("enabled, onChange = s::setProactiveEnabled)"))
        assertTrue(page.contains("ProactiveConsentSheet("))
        assertTrue(page.contains("proactiveRequestsToday("))
        assertTrue(page.contains("setProactiveDailyRequests"))
        // On but never chosen (switched on before E6): the row says so instead of staying silent.
        assertTrue(page.contains("R.string.proactive_apps_none"))
    }

    @Test
    fun `the sheet lists pre-ticked apps, searches, and saves the choice before turning on`() {
        listOf("ProactiveApps.suggest(", "ModalBottomSheet(", "setProactiveApps(", "setProactiveEnabled(true)", "proactive_consent_search")
            .forEach { assertTrue(it, sheet.contains(it)) }
    }

    @Test
    fun `consent strings exist in both languages`() {
        val keys =
            listOf(
                "proactive_consent_title", "proactive_consent_reads", "proactive_consent_where_model", "proactive_consent_where_local",
                "proactive_consent_cap", "proactive_consent_estimate", "proactive_consent_empty", "proactive_consent_search",
                "proactive_consent_turn_on", "proactive_consent_save", "proactive_consent_cancel",
                "proactive_requests_today", "proactive_requests_cap", "proactive_apps_none",
            )
        listOf("values", "values-tr").forEach { d ->
            val xml = File("../proactive/src/main/res/$d/strings_proactive.xml").readText()
            keys.forEach { assertTrue("$d: $it", xml.contains("name=\"$it\"")) }
        }
    }
}
