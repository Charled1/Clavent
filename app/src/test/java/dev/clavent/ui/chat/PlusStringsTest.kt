package dev.clavent.ui.chat

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E1: every "+" sheet text exists in English and Turkish; the skill prefix and run card name their subject. */
class PlusStringsTest {
    private val files = listOf("values", "values-tr").associateWith { File("src/main/res/$it/strings_chat.xml").readText() }

    @Test
    fun `plus sheet strings exist in both languages`() {
        val keys =
            listOf(
                "plus_camera", "plus_photos", "plus_files", "plus_clipboard", "plus_lists", "plus_saved", "plus_skills",
                "plus_templates", "plus_none", "plus_clip_empty", "plus_list_empty", "plus_skill_prefix",
                "plus_template_run_title", "plus_template_run_desc", "plus_template_run", "plus_template_started",
                "plus_template_failed", "plus_back", "plus_camera_missing",
            )
        files.forEach { (dir, xml) -> keys.forEach { k -> assertTrue("$dir: $k", xml.contains("name=\"$k\"")) } }
    }

    @Test
    fun `skill prefix and run card carry their placeholders`() {
        files.forEach { (dir, xml) ->
            fun line(k: String) = xml.lines().first { it.contains("name=\"$k\"") }
            assertTrue(dir, line("plus_skill_prefix").contains("%1\$s"))
            assertTrue(dir, line("plus_template_run_desc").contains("%1\$s") && line("plus_template_run_desc").contains("%2\$d"))
        }
    }
}
