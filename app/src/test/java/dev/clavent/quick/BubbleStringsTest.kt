package dev.clavent.quick

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Bubble gesture strings (spec 2026-11-27-orion-bubble-design §3): the look prompt exists, the old menu strings are gone. */
class BubbleStringsTest {
    private val files = listOf("values", "values-tr").map { File("src/main/res/$it/strings_chat.xml").readText() }

    private fun has(
        xml: String,
        name: String,
    ) = xml.contains("name=\"$name\"")

    @Test
    fun `look prompt exists in both languages`() {
        files.forEach { assertTrue(has(it, "bubble_prompt_look")) }
    }

    @Test
    fun `card actions exist in both languages`() {
        files.forEach { xml ->
            listOf("card_act_summarize", "card_act_translate", "card_act_open", "card_act_hide").forEach {
                assertTrue(it, has(xml, it))
            }
        }
    }

    @Test
    fun `old menu labels are gone`() {
        files.forEach { xml ->
            listOf("bubble_act_summarize", "bubble_act_translate", "bubble_act_open", "bubble_act_hide").forEach {
                assertFalse(it, has(xml, it))
            }
        }
    }

    @Test
    fun `menu-only strings are gone`() {
        files.forEach {
            assertFalse(has(it, "bubble_act_voice"))
            assertFalse(has(it, "bubble_act_stop"))
        }
    }

    @Test
    fun `pill expand label exists in both languages`() {
        files.forEach { xml ->
            val line = xml.lines().first { it.contains("name=\"bubble_panel_expand\"") }
            assertTrue(line, line.isNotBlank())
        }
    }

    @Test
    fun `step counter has both numbers and the status in both languages`() {
        files.forEach { xml ->
            val line = xml.lines().first { it.contains("name=\"bubble_step\"") }
            listOf("%1\$d", "%2\$d", "%3\$s").forEach { assertTrue(line, line.contains(it)) }
        }
    }
}
