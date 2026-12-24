package dev.clavent.bubble

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A2/A3 user-visible texts exist in both languages (CLAUDE.md rule 5). */
class ScreenAssistantStringsTest {
    private val chat = listOf("values", "values-tr").map { File("src/main/res/$it/strings_chat.xml").readText() }
    private val settings =
        listOf("values", "values-tr").map { File("src/main/res/$it/strings_settings.xml").readText() }

    private fun line(
        xml: String,
        name: String,
    ): String {
        val found = xml.lines().firstOrNull { it.contains("name=\"$name\"") }
        assertTrue("missing string: $name", found != null)
        return found!!
    }

    @Test fun `look strip and preview strings exist in both languages`() {
        val names =
            listOf(
                "bubble_look_what",
                "bubble_look_hint",
                "bubble_look_send_desc",
                "bubble_look_only_on_tap",
                "screen_preview_title",
                "screen_preview_meta",
                "screen_preview_note",
                "screen_preview_send",
                "screen_preview_cancel",
                "screen_look_secure_blocked",
                "screen_look_off_blocked",
                "screen_look_busy",
                "bubble_prompt_do",
                "bubble_do_what",
                "bubble_do_hint",
                "bubble_do_send_desc",
                "bubble_do_note",
                "screen_do_title",
                "screen_do_meta",
                "screen_do_note",
                "screen_do_password_note",
                "screen_do_finance_blocked",
                "screen_do_empty_instruction",
            )
        chat.forEach { xml -> names.forEach { name -> assertTrue(name, line(xml, name).isNotBlank()) } }
    }

    @Test fun `formatted strings keep their placeholders in both languages`() {
        chat.forEach { xml ->
            assertTrue(line(xml, "screen_preview_meta").contains("%1\$s"))
            assertTrue(line(xml, "screen_preview_meta").contains("%2\$d"))
            assertTrue(line(xml, "screen_look_off_blocked").contains("%1\$s"))
            assertTrue(line(xml, "bubble_prompt_do").contains("%1\$s"))
            assertTrue(line(xml, "bubble_prompt_do").contains("%2\$d"))
            assertTrue(line(xml, "screen_do_meta").contains("%1\$s"))
            assertTrue(line(xml, "screen_do_meta").contains("%2\$d"))
            assertTrue(line(xml, "screen_do_finance_blocked").contains("%1\$s"))
        }
    }

    @Test fun `the do prompt states the step cap and the finance stop in English`() {
        val en = chat.first()
        assertTrue(line(en, "bubble_prompt_do").contains("finance"))
        assertTrue(line(en, "bubble_prompt_do").contains("scope"))
    }

    @Test fun `show-before-sending setting exists in both languages`() {
        settings.forEach { xml ->
            assertTrue(line(xml, "screen_look_preview_label").isNotBlank())
            assertTrue(line(xml, "screen_look_preview_desc").isNotBlank())
        }
    }
}
