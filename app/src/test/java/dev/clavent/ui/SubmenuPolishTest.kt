package dev.clavent.ui

import dev.clavent.R
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** F round 1 (spec 2026-11-29-submenu-polish-design). */
class SubmenuPolishTest {
    @Test
    fun `the decision model is a choice with a custom field`() {
        val src = File("src/main/java/dev/clavent/ui/settings/DecisionFields.kt").readText()
        assertTrue(src.contains("R.string.decision_model_default"))
        assertTrue(src.contains("R.string.decision_model_custom"))
        listOf("values", "values-tr").forEach { d ->
            val all = File("src/main/res/$d").listFiles()!!.filter { it.name.startsWith("strings") }.joinToString { it.readText() }
            listOf("decision_model_default", "decision_model_custom").forEach { assertTrue("$d $it", all.contains("name=\"$it\"")) }
        }
    }
}
