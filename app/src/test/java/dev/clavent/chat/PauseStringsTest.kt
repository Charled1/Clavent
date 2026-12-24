package dev.clavent.chat

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** D.14: every pause text exists in English and Turkish. */
class PauseStringsTest {
    private val files =
        listOf("values", "values-tr").associateWith { d ->
            listOf("strings.xml", "strings_chat.xml").joinToString("\n") { File("src/main/res/$d/$it").readText() }
        }

    @Test
    fun `pause strings exist in both languages`() {
        val keys = listOf("pause_action", "resume_action", "stop_action", "working_paused", "chat_paused_strip", "pause_stopped_result")
        files.forEach { (dir, xml) -> keys.forEach { k -> assertTrue("$dir: $k", xml.contains("name=\"$k\"")) } }
    }
}
