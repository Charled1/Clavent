package dev.clavent.ui.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Decision model (Stitch 10): stateless Stitch content wired by DecisionSection.
 * Behaviour must stay intact: master toggle on turns all decisions on, off turns enabled off,
 * service/key/model/try/recent/decision toggles and nav paths remain wired.
 */
class DecisionStitchTest {
    private fun src(path: String) = File("src/main/java/dev/clavent/$path").readText()

    private val stitch = src("ui/settings/DecisionStitch.kt") + src("ui/settings/DecisionFields.kt")
    private val page = src("ui/settings/DecisionSection.kt")
    private val settings = src("ui/SettingsScreen.kt")

    @Test fun `stitch content and wiring exist`() {
        assertTrue(stitch.contains("internal fun DecisionContent("))
        assertTrue(page.contains("DecisionContent("))
        assertTrue(page.contains("fun DecisionSection("))
    }

    @Test fun `live stats and probe stay wired in section`() {
        assertTrue("decisions.stats.state" in page)
        assertTrue("decisions.probe(" in page)
        assertFalse("put(\"message\", \"Hello\")" in page)
    }

    @Test fun `master toggle and decision switches stay wired`() {
        val all = stitch + page
        assertTrue(all.contains("setDecision"))
        assertTrue(all.contains("filter = true"))
        assertTrue(all.contains("screenState = true"))
        assertTrue(all.contains("describedTap = true"))
        assertTrue(all.contains("intent = true"))
        assertTrue(all.contains("routes = true"))
        assertTrue(all.contains("enabled = false"))
    }

    @Test fun `service key model try and recent stay wired`() {
        val all = stitch + page
        assertTrue(all.contains("DecisionService.TYPESAFE"))
        assertTrue(all.contains("DecisionService.OPENROUTER"))
        assertTrue(all.contains("DecisionService.CUSTOM_SYSTEM_ONE"))
        assertTrue(all.contains("DecisionService.CHAT_MODEL"))
        assertTrue(all.contains("app.secrets.put"))
        assertTrue(all.contains("R.string.decision_try"))
        assertTrue(all.contains("R.string.decision_recent"))
        assertTrue(all.contains("NavPathsRow("))
    }

    @Test fun `settings routes decision to section and models page does not own it`() {
        assertTrue("SettingsPage.DECISION ->" in settings)
        val models = settings.substringAfter("SettingsPage.MODELS -> {").substringBefore("SettingsPage.DECISION ->")
        assertFalse(models, "DecisionSection(app)" in models)
    }

    @Test fun `no todo or invented fields`() {
        val all = stitch + page
        assertFalse(all.contains("TODO"))
        assertFalse(all.contains("latencyChart"))
        assertFalse(all.contains("tokenUsage"))
    }

    @Test fun `decision strings exist in both languages`() {
        val keys =
            listOf(
                "decision_title",
                "decision_service",
                "decision_filter",
                "decision_state",
                "decision_tap",
                "decision_intent",
                "decision_try",
                "decision_recent",
            )
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings_settings.xml").readText()
            keys.forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }
}
