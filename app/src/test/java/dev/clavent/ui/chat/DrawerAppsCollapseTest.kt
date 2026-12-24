package dev.clavent.ui.chat

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** User 2026-12-06: chats were squeezed at the bottom; the app tiles fold behind one header and open on a tap. */
class DrawerAppsCollapseTest {
    private val drawer = File("src/main/java/dev/clavent/ui/chat/ChatDrawer.kt").readText()

    @Test
    fun `tiles show only while the apps header is open and the choice is kept`() {
        val open = drawer.indexOf("if (appsOpen)")
        val grid = drawer.indexOf("tiles.chunked(4)")
        assertTrue(open in 0 until grid)
        assertTrue(drawer.contains("\"drawer_apps_open\""))
        assertTrue(drawer.contains("R.string.drawer_apps_title"))
        // A waiting badge stays visible while the tiles are folded.
        assertTrue(drawer.contains("tiles.sumOf { it.badge }"))
    }

    @Test
    fun `header texts exist in both languages`() {
        for (dir in listOf("values", "values-tr")) {
            val s = File("src/main/res/$dir/strings_chat.xml").readText()
            for (k in listOf("drawer_apps_title", "drawer_apps_expand", "drawer_apps_collapse")) assertTrue("$dir $k", s.contains("name=\"$k\""))
        }
    }
}
