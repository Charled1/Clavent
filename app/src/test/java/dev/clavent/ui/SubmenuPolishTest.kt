package dev.clavent.ui

import dev.clavent.R
import dev.clavent.automation.Trigger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** F round 1 (spec 2026-11-29-submenu-polish-design). */
class SubmenuPolishTest {
    // The editor is its own full-screen page (TaskEditorPage + timeline); helpers stay in AutomationScreen.
    private val timeline = File("src/main/java/dev/clavent/ui/TaskEditorTimeline.kt").readText()
    private val steps = File("src/main/java/dev/clavent/ui/TaskEditorSteps.kt").readText()
    private val page =
        File("src/main/java/dev/clavent/ui/TaskEditorPage.kt").readText() + timeline + steps +
            File("src/main/java/dev/clavent/ui/TaskEditorRunHistory.kt").readText()
    private val auto = File("src/main/java/dev/clavent/ui/AutomationScreen.kt").readText() + page
    private val editor = timeline + steps

    @Test
    fun `the editor shows its error under the trigger fields, not at the bottom`() {
        val error = editor.indexOf("TriggerError(state.error)")
        assertTrue("TriggerError missing", error > 0)
        assertTrue("error must come before the condition field", error < editor.indexOf("R.string.task_condition)"))
        assertFalse(editor.contains("error?.let { Text(stringResource(it)"))
    }

    @Test
    fun `a new weekly trigger starts with no day and asks for one`() {
        assertTrue(auto.contains("var days by mutableStateOf(initial.trigger.days ?: emptyList())"))
        assertEquals(
            dev.clavent.automation.R.string.trigger_bad_days,
            Trigger("weekly", "08:00", days = emptyList()).problem(),
        )
    }

    @Test
    fun `allowed tools are chips in every task dialog`() {
        assertFalse(auto.contains("R.string.task_allowed_tools_hint"))
        assertEquals(3, Regex("""ToolChips\(""").findAll(auto).count() - 1)
    }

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
