package dev.clavent.chat

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** D.13: every per-chat model and branch text exists in English and Turkish. */
class SessionStringsTest {
    private val files = listOf("values", "values-tr").associateWith { File("src/main/res/$it/strings.xml").readText() }

    @Test
    fun `d13 strings exist in both languages`() {
        val keys =
            listOf(
                "chat_route_fell_back", "chat_route_reset", "chat_route_custom", "chat_retry", "chat_branch_busy",
                "chat_branch_name", "chat_branch_failed", "chat_editing", "chat_editing_cancel",
            )
        files.forEach { (dir, xml) ->
            keys.forEach { k -> assertTrue("$dir: $k", xml.contains("name=\"$k\"")) }
        }
    }

    @Test
    fun `custom route text names the model`() {
        files.forEach { (dir, xml) ->
            val line = xml.lines().first { it.contains("name=\"chat_route_custom\"") }
            assertTrue("$dir: $line", line.contains("%1\$s"))
        }
    }
}
