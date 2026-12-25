package dev.clavent.ui.chat

import dev.clavent.sourceText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Design plan Faz 1 (user 2026-11-29): the drawer is app tiles. */
class HomeLayoutTest {
    private val drawer = File("src/main/java/dev/clavent/ui/chat/ChatDrawer.kt").readText()
    private val chat = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")

    @Test fun `drawer opens with app tiles and keeps settings at the bottom`() {
        assertTrue("DrawerTile(" in drawer)
        assertTrue("onOpenTraces" in drawer)
        assertTrue(drawer.indexOf("DrawerFooter(") > drawer.indexOf("LazyColumn("))
        assertFalse("rows replaced by tiles", "DestinationRow(CpIcons.Wallet" in drawer)
    }

    @Test fun `trace page moves from the chat bar into the drawer`() {
        val bar = chat.substringAfter("CpTopBar(").substringBefore("var livePip")
        assertFalse(bar, "R.string.trace_open" in bar)
        assertTrue("onOpenTraces = { showTrace = true" in chat)
    }
}
