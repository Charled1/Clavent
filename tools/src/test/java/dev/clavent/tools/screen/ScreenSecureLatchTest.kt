package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A10 FLAG_SECURE latch: once a package's window answers protected, later reads return nothing. */
class ScreenSecureLatchTest {
    private fun node(text: String) =
        UiNode(
            className = "android.widget.TextView",
            text = text,
            desc = null,
            hint = null,
            viewId = "com.bank:id/balance",
            left = 0,
            top = 0,
            right = 100,
            bottom = 50,
        )

    private fun session() = ScreenSession(appLabel = { it })

    @Test fun `a latched package reads protected while other packages stay readable`() {
        val session = session()
        val bank = node("Bakiye: 12.400 TL")
        assertEquals(1, session.nodesForRead("com.bank", listOf(bank)).size)
        session.latchSecure("com.bank")
        assertTrue(session.isSecureLatched("com.bank"))
        assertFalse(session.isSecureLatched("com.whatsapp"))
        assertFalse(session.isSecureLatched(null))
        assertEquals(emptyList<UiNode>(), session.nodesForRead("com.bank", listOf(bank)))
        assertEquals(1, session.nodesForRead("com.whatsapp", listOf(bank)).size)
    }

    @Test fun `rendering a latched package returns the protected text and no node text`() {
        val session = session()
        session.latchSecure("com.bank")
        val read =
            ScreenSession.Read(
                packageName = "com.bank",
                ids = listOf("e1"),
                nodes = listOf(node("Bakiye: 12.400 TL")),
                infos = emptyList(),
                fingerprint = 7,
                number = 1,
            )
        val rendered = session.render(read, 6_000)
        assertEquals(PROTECTED_SCREEN_TEXT, rendered)
        assertFalse(rendered.contains("12.400"))
    }

    @Test fun `a screenshot error 6 latches through the note helper, other codes do not`() {
        val session = session()
        val transient = session.ocrFailureNote("com.video", 3)
        assertEquals("\n(OCR fallback unavailable: screenshot code 3)", transient)
        assertFalse(session.isSecureLatched("com.video"))
        val protectedNote = session.ocrFailureNote("com.bank", 6)
        assertEquals("\n(OCR fallback unavailable: screenshot code 6)", protectedNote)
        assertTrue(session.isSecureLatched("com.bank"))
    }

    @Test fun `latching an unknown package is a no-op`() {
        val session = session()
        session.latchSecure(null)
        session.latchSecure("   ")
        assertFalse(session.isSecureLatched(null))
        assertFalse(session.isSecureLatched("   "))
    }
}
