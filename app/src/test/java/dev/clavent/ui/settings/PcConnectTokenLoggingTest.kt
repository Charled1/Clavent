package dev.clavent.ui.settings

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Source guard for the PC connect block: the phone-mcp token flows through these files only to the
 * gated clipboard copies, so no line may pass a token (or anything else) to a log call. These files
 * currently log nothing at all; keep it that way.
 */
class PcConnectTokenLoggingTest {
    private val sources =
        listOf(
            "src/main/java/dev/clavent/ui/settings/PcConnectRows.kt",
            "src/main/java/dev/clavent/ui/settings/PcConnectSnippets.kt",
            "src/main/java/dev/clavent/ui/settings/SensitiveClipboard.kt",
        ).map { File(it).readLines() }

    @Test fun `no pc connect source passes a token to a log call`() {
        sources.forEach { lines ->
            lines.forEach { line ->
                val mentionsToken = line.contains("token", ignoreCase = true)
                val mentionsLog = line.contains("Log.") || line.contains("println(")
                assertTrue("token reached a log call: $line", !(mentionsToken && mentionsLog))
            }
        }
    }

    @Test fun `pc connect sources contain no log calls at all`() {
        sources.forEach { lines ->
            lines.forEach { line ->
                assertTrue("log call in pc connect source: $line", !line.contains("Log."))
                assertTrue("println in pc connect source: $line", !line.contains("println("))
            }
        }
    }
}
