package dev.clavent.decision

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Settings → Models → Decision model texts exist in both languages (plan 2026-11-27-decision-model Task 6). */
class DecisionStringsTest {
    private val keys =
        listOf(
            "decision_title", "decision_service", "decision_service_typesafe", "decision_service_openrouter",
            "decision_service_custom", "decision_service_chat", "decision_url", "decision_model",
            "decision_filter", "decision_filter_desc", "decision_state",
            "decision_state_desc", "decision_tap", "decision_tap_desc", "decision_intent", "decision_intent_desc", "decision_key",
        )

    @Test
    fun `every decision string exists in en and tr`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml = File("src/main/res/$dir/strings_settings.xml").readText()
            keys.forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }
}
