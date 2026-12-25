package dev.clavent.ui.chat

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** User 2026-12-06: chats were squeezed at the bottom; what is used less folds behind one line and opens on a tap. */
class DrawerAppsCollapseTest {
    private val drawer = File("src/main/java/dev/clavent/ui/chat/ChatDrawer.kt").readText()

    @Test
    fun `the less used places start folded and the choice is kept`() {
        assertTrue(drawer.contains("getBoolean(\"drawer_more_open\", false)"))
        assertTrue(drawer.contains("putBoolean(\"drawer_more_open\", it)"))
    }
}
