package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Phone screenshot 2026-11-29: the tools took the row first and the last button ran off the right edge. In the shared field
 * only the text is weighted, so it is measured last and the buttons always fit.
 */
class ComposerFitTest {
    private val src = File("src/main/java/dev/clavent/ui/chat/ComposerField.kt").readText()

    @Test
    fun `only the text gives way, never a button`() {
        assertEquals(1, src.split("weight(1f)").size - 1)
        assertTrue(src.contains("modifier = Modifier.weight(1f).focusRequester(focus)"))
    }
}
