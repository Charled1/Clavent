package dev.clavent.ui

import dev.clavent.sourceText
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Phone screenshot 2026-11-29: two mode lines, the background strip and a 180 dp live preview left the chat a thin
 * strip. User pick "B + D": the modes share one line; the live screen is a "now playing" bar above the composer (D),
 * and a tap pops it out as a draggable mini window over the chat (B); a tap on that window opens it full screen.
 */
class ChatTopCompactTest {
    private val chat = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")
    private val card = File("src/main/java/dev/clavent/ui/chat/LiveBackgroundCard.kt").readText()

    @Test
    fun `the mode stands once, under the field, with the full approval toggle`() {
        assertFalse(chat.contains("ModePill("))
        assertTrue(File("src/main/java/dev/clavent/ui/chat/ComposerTools.kt").readText().contains("FullApprovalMenuItem(app)"))
        assertTrue(File("src/main/java/dev/clavent/ui/ChatApprovals.kt").readText().contains("app.approvals.setFull(!full)"))
        assertFalse("the model stands under the field too", chat.contains("dshModel"))
        assertFalse(chat.contains("ModeBanner(app)"))
        assertFalse(chat.contains("FullApprovalToggle(app)"))
        assertFalse(chat.contains("WorkModeBanner(app)"))
        assertFalse(chat.contains("FullApprovalBanner(app.approvals)"))
    }

    @Test
    fun `the live screen is a bar above the composer, not a box under the top bar`() {
        assertFalse(chat.contains("LiveBackgroundCard(app)"))
        val tray = chat.indexOf("ChatTray(")
        assertTrue(tray > 0 && tray < chat.indexOf("ChatComposer(\n"))
        assertTrue(File("src/main/java/dev/clavent/ui/ChatTray.kt").readText().contains("LiveRunBar("))
        assertFalse(card.contains("height(180.dp)"))
    }

    @Test
    fun `the live window opens by itself when the agent starts to work on the screen`() =
        assertTrue(chat.contains("var livePip by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(true) }"))

    @Test
    fun `a tap pops out a draggable mini window that opens full screen`() {
        assertTrue(chat.contains("LivePip("))
        assertTrue(card.contains("detectDragGestures"))
        assertTrue(card.contains("enlarged = true"))
    }

    @Test
    fun `bar strings exist in both languages`() {
        listOf("values", "values-tr").forEach { d ->
            val xml = File("src/main/res/$d/strings_chat.xml").readText()
            listOf("bg_live_title", "bg_live_working", "bg_live_pip", "bg_live_pip_close").forEach {
                assertTrue("$d: $it", xml.contains("name=\"$it\""))
            }
        }
    }
}
