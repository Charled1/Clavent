package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A6: OCR backs up screen_read only when the accessibility tree has nothing usable, and never on a password screen. */
class ScreenOcrFallbackTest {
    @Test fun failedCaptureExplainsBothReadPathsAndPreservesTheTree() {
        val result = ScreenOcrFallback.unavailable("original tree")
        assertTrue(result.contains("accessibility"))
        assertTrue(result.contains("OCR could not capture"))
        assertTrue(result.endsWith("original tree"))
    }

    private fun node(
        text: String? = null,
        desc: String? = null,
        clickable: Boolean = false,
        password: Boolean = false,
    ) = UiNode(
        "android.view.View",
        text,
        desc,
        hint = null,
        viewId = null,
        left = 0,
        top = 0,
        right = 100,
        bottom = 100,
        clickable = clickable,
        password = password,
    )

    @Test fun `an empty or blind tree falls back to OCR`() {
        assertTrue(ScreenOcrFallback.shouldUse(emptyList()))
        assertTrue(ScreenOcrFallback.shouldUse(listOf(node(desc = "Game view"))))
    }

    @Test fun `a tree with usable elements does not fall back`() {
        assertFalse(ScreenOcrFallback.shouldUse(listOf(node(text = "Merhaba"))))
        assertFalse(ScreenOcrFallback.shouldUse(listOf(node(clickable = true))))
    }

    @Test fun `a password screen never falls back to OCR`() {
        assertFalse(ScreenOcrFallback.shouldUse(listOf(node(password = true))))
    }

    @Test fun `scaled OCR coordinates land on screen pixels for screen_tap`() {
        val scaled =
            ScreenOcrFallback.scaled(
                lines = listOf(OcrLine("Gönder", 640, 320)),
                fromWidth = 1280,
                fromHeight = 640,
                toWidth = 2560,
                toHeight = 1280,
            )
        assertEquals(listOf(OcrLine("Gönder", 1280, 640)), scaled)
    }

    @Test fun `unscaled OCR coordinates stay untouched and bad sizes are safe`() {
        val lines = listOf(OcrLine("Gönder", 640, 320))
        assertEquals(lines, ScreenOcrFallback.scaled(lines, 1280, 640, 1280, 640))
        assertEquals(lines, ScreenOcrFallback.scaled(lines, 0, 0, 1280, 640))
        assertEquals(lines, ScreenOcrFallback.scaled(lines, 1280, 640, 0, 0))
    }
}
