package dev.clavent.ui

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Phone screenshot 2026-11-29: the plus, shield and model chip took the row first, so Mic + Pause + the 48 dp Stop ran off
 * the right edge. The left tools must sit in a weighted Row, measured after the fixed buttons, so they shrink instead.
 */
class ComposerFitTest {
    private val src = File("src/main/java/dev/clavent/ui/ChatScreen.kt").readText()

    @Test
    fun `the composer tools shrink so Stop always fits`() {
        val tools = src.indexOf("dev.clavent.ui.chat.ComposerActions(")
        val before = src.substring(src.lastIndexOf("if (tools != null) {", tools), tools)
        assertTrue(before, before.contains("Row(Modifier.weight(1f)"))
    }
}
