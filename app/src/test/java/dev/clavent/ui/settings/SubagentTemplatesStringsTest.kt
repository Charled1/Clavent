package dev.clavent.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Stitch 42 page texts exist in both languages. */
class SubagentTemplatesStringsTest {
    private val keys =
        listOf(
            "subagent_templates_title", "subagent_templates_count",
            "subagent_templates_new", "subagent_templates_note",
            "subagent_templates_next_launch", "subagent_templates_unrestricted",
            "subagent_template_edit", "subagent_template_new_title", "subagent_template_edit_title",
            "subagent_template_name", "subagent_template_name_hint", "subagent_template_description",
            "subagent_template_description_hint", "subagent_template_instructions",
            "subagent_template_instructions_hint", "subagent_template_tools", "subagent_template_tools_hint",
            "subagent_template_delete_title", "subagent_template_delete_body",
            "subagent_template_error_name", "subagent_template_error_description",
            "subagent_template_error_instructions", "subagent_template_error_tool",
            "subagent_template_error_id", "subagent_template_error_generic",
            "subagent_tools_web", "subagent_tools_files_read", "subagent_tools_files_write",
            "subagent_tools_shell", "subagent_tools_budget", "subagent_tools_calendar",
            "subagent_tools_screen", "subagent_tools_docs", "subagent_tools_skill",
            "subagent_preset_researcher", "subagent_preset_researcher_desc",
            "subagent_preset_budget", "subagent_preset_budget_desc",
            "subagent_preset_calendar", "subagent_preset_calendar_desc",
            "subagent_preset_document", "subagent_preset_document_desc",
            "subagent_preset_screen", "subagent_preset_screen_desc",
        )

    @Test fun `every template string exists in en and tr`() {
        listOf("values", "values-tr").forEach { dir ->
            val xml =
                File("src/main/res/$dir")
                    .listFiles { f -> f.name.startsWith("strings") }!!
                    .joinToString("") { it.readText() }
            keys.forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }
}
