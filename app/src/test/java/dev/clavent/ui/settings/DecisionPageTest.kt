package dev.clavent.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** User 2026-11-29: the decision model gets its own page that says plainly whether it is on and working, with a Try box. */
class DecisionPageTest {
    private val page = File("src/main/java/dev/clavent/ui/settings/DecisionSection.kt").readText()
    private val settings = File("src/main/java/dev/clavent/ui/SettingsScreen.kt").readText()

    @Test fun `page shows live counts and a real try`() {
        assertTrue("decisions.stats.state" in page)
        assertTrue("decisions.probe(" in page)
        assertFalse("the old Hello-only test is gone", "put(\"message\", \"Hello\")" in page)
    }

    @Test fun `decision page is routed and the models page no longer carries it`() {
        assertTrue("SettingsPage.DECISION ->" in settings)
        val models = settings.substringAfter("SettingsPage.MODELS -> {").substringBefore("SettingsPage.DECISION ->")
        assertFalse(models, "DecisionSection(app)" in models)
    }
}
