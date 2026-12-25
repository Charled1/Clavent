package dev.clavent.ui.theme

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Swept screens take spacing and corners from Space/Radius: no bare N.dp inside padding/spacedBy/RoundedCornerShape. */
class SpacingScanTest {
    private val screens =
        listOf(
            "ui/AutomationScreen.kt",
            "ui/chat/ChatDrawer.kt",
            "ui/MemoryScreen.kt",
            "ui/ChecklistScreen.kt",
            "ui/memory/MemoryPage.kt",
            "ui/memory/AboutYouView.kt",
            "ui/SavedSearchBox.kt",
            "ui/ChatScreen.kt",
        )
    private val bare = Regex("""(padding|spacedBy|RoundedCornerShape)\([^)]*\b\d+(\.\d+)?\.dp""")

    @Test fun `swept screens use spacing tokens`() {
        val hits =
            screens.flatMap { path ->
                File("src/main/java/dev/clavent/$path").readLines().mapIndexedNotNull { i, line ->
                    if (bare.containsMatchIn(line)) "$path:${i + 1}: ${line.trim()}" else null
                }
            }
        assertTrue("bare dp:\n" + hits.joinToString("\n"), hits.isEmpty())
    }
}
