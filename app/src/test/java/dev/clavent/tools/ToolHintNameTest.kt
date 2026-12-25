package dev.clavent.tools

import dev.clavent.tools.files.AgentFolder
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Tool hints the model relays to the user name the app as the system lists it (app_name = "Clavent"). */
class ToolHintNameTest {
    @Test fun `tool hints use the current app name`() {
        val oldName = Regex("""\b(Claude Phone|Orion)\b""")
        val hits =
            listOf("src", "../tools/src").asSequence()
                .flatMap { File(it, "main/java/dev/clavent/tools").walkTopDown() }
                .filter { it.extension == "kt" }
                .flatMap { f ->
                    f.readLines().mapIndexedNotNull { i, line ->
                        val code = line.trim()
                        if (code.startsWith("//") || code.startsWith("/*") || code.startsWith("*")) return@mapIndexedNotNull null
                        if (oldName.containsMatchIn(code.replace(AgentFolder.FORMER, ""))) "${f.name}:${i + 1}" else null
                    }
                }.toList()
        assertTrue("still use a former name: $hits", hits.isEmpty())
    }
}
