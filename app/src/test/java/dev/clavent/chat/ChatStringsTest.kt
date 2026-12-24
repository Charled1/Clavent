package dev.clavent.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** PLAN item 9: a dsh engine that cannot start says so in the chat, naming Clavent, not Claude Code. */
class ChatStringsTest {
    private val files = listOf("values", "values-tr").map { File("src/main/res/$it/strings_chat.xml").readText() }

    @Test
    fun `provider error and approval ux strings exist in both languages`() {
        // UX bulguları 1/5: every key the chat shows for a provider failure or an approval expiry.
        val placeholders =
            mapOf(
                "provider_error_rate_limit" to emptyList<String>(),
                "provider_error_auth" to emptyList(),
                "provider_error_server" to emptyList(),
                "provider_error_timeout" to emptyList(),
                "provider_error_empty" to emptyList(),
                "provider_error_network" to emptyList(),
                "chat_retrying" to listOf("%1\$d", "%2\$d"),
                "approval_time_left" to listOf("%1\$d"),
                "approval_expired_notice" to emptyList(),
                "approval_expired_again" to emptyList(),
                "approval_expired_retry_prompt" to listOf("%1\$s"),
                "approval_stale" to emptyList(),
            )
        files.forEach { xml ->
            placeholders.forEach { (name, args) ->
                val line = xml.lines().firstOrNull { it.contains("name=\"$name\"") }
                assertTrue("missing string $name", line != null)
                args.forEach { arg -> assertTrue("$name must contain $arg: $line", line!!.contains(arg)) }
            }
        }
    }

    @Test
    fun `dsh start failure has its own text with the reason in both languages`() {
        files.forEach { xml ->
            val line = xml.lines().first { it.contains("name=\"chat_dsh_start_failed\"") }
            assertTrue(line, line.contains("%1\$s"))
            assertTrue(line, line.contains("Clavent"))
            assertFalse(line, line.contains("Claude Code"))
        }
    }

    @Test
    fun `a saved skill draft notice names the draft in both languages`() {
        files.forEach { xml ->
            val line = xml.lines().firstOrNull { it.contains("name=\"skill_draft_saved_notice\"") }
            assertTrue("missing skill_draft_saved_notice", line != null)
            assertTrue(line!!, line.contains("%1\$s"))
        }
    }
}
