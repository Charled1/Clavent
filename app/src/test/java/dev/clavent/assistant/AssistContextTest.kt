package dev.clavent.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Spec 2026-12-06 (B): the sheet names the screen it sees; the model gets only the app line, screen text via screen_read. */
class AssistContextTest {
    @Test fun `app and window title, title dropped when it only repeats the app`() {
        assertEquals(AssistContext.Ctx("WhatsApp", "Ahmet"), AssistContext.from("WhatsApp", "  Ahmet "))
        assertEquals(AssistContext.Ctx("WhatsApp", null), AssistContext.from("WhatsApp", "WhatsApp"))
        assertEquals(AssistContext.Ctx("WhatsApp", null), AssistContext.from("WhatsApp", ""))
        assertNull(AssistContext.from(null, "Ahmet"))
        assertNull(AssistContext.from(" ", null))
    }

    @Test fun `a long title is cut`() {
        val c = AssistContext.from("Chrome", "x".repeat(200))!!
        assertTrue(c.title!!.length <= AssistContext.TITLE_MAX + 1)
    }

    @Test fun `three chips - summarize first, then the app's own ideas, no repeats`() {
        assertEquals(listOf("Özetle", "A", "B"), AssistChips.pick(listOf("A", "Özetle", "B", "C"), "Özetle"))
        assertEquals(listOf("Özetle"), AssistChips.pick(emptyList(), "Özetle"))
    }

    @Test fun `the session keeps the screen out of the prompt`() {
        val s = File("src/main/java/dev/clavent/assistant/ClaventAssistSession.kt").readText()
        assertTrue(s.contains("onHandleAssist("))
        assertTrue(s.contains("AssistContext.from("))
        assertTrue(!s.contains("getText()") && !s.contains(".text?.toString()"))
    }
}
