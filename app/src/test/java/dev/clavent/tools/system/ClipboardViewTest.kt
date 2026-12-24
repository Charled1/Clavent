package dev.clavent.tools.system

import dev.clavent.mcp.Effect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** PLAN 2026-12-04 §2: clipboard_read never hands a password, code or key to the model. */
class ClipboardViewTest {
    @Test fun `plain text comes back inside untrusted`() {
        val r = clipboardView("toplantı linki https://meet.example/abc", sensitive = false)
        assertEquals(Effect.NO_CHANGE, r.effect)
        assertTrue(r.text.contains("<untrusted"))
        assertTrue(r.text.contains("https://meet.example/abc"))
    }

    @Test fun `a clip marked sensitive is not read`() {
        val r = clipboardView("hunter2", sensitive = true)
        assertFalse(r.text.contains("hunter2"))
        assertTrue(r.text.contains("sensitive"))
    }

    @Test fun `codes and keys inside the text are masked`() {
        val r = clipboardView("doğrulama kodu 482913, key sk-proj-abcdefghijklmnop", sensitive = false)
        assertFalse(r.text.contains("482913"))
        assertFalse(r.text.contains("sk-proj-abcdefghijklmnop"))
        assertTrue(r.text.contains("[redacted:"))
    }

    @Test fun `nothing readable says why`() {
        val r = clipboardView(null, sensitive = false)
        assertEquals(Effect.NO_CHANGE, r.effect)
        assertTrue(r.text.contains("in front"))
    }

    @Test fun `long text is cut and says so`() {
        val r = clipboardView("a".repeat(9_000), sensitive = false, maxChars = 100)
        assertTrue(r.text.contains("a".repeat(100)))
        assertFalse(r.text.contains("a".repeat(101)))
        assertTrue(r.text.contains("9000 characters"))
    }
}
