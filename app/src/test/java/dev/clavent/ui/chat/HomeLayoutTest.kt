package dev.clavent.ui.chat

import dev.clavent.sourceText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** User 2026-12-26: the drawer is half of the home page: the areas on their orbit, then the chats. */
class HomeLayoutTest {
    private val drawer = File("src/main/java/dev/clavent/ui/chat/ChatDrawer.kt").readText()
    private val chat = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")

    @Test fun `drawer opens with the areas and keeps settings at the bottom`() {
        assertTrue("DrawerOrbit(" in drawer)
        assertTrue("onOpenTraces" in drawer)
        assertTrue(drawer.indexOf("CpSearchField(") > drawer.indexOf("LazyColumn("))
        assertTrue(drawer.indexOf("Destination.SETTINGS") > drawer.indexOf("CpSearchField("))
    }

    @Test fun `trace page opens from the running work, not from the chat bar`() {
        val bar = chat.substringAfter("CpTopBar(").substringBefore("var livePip")
        assertFalse(bar, "R.string.trace_open" in bar)
        assertTrue("onTrace = { showTrace = true }" in chat)
    }
}
