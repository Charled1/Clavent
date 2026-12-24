package dev.clavent.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A5: a session made by a removed engine (Claude Code/OpenCode in proot) opens read-only on the chat screen. */
class LegacyArchiveTest {
    @Test fun `legacy session is read-only and hides the composer`() {
        val state = chatScreenState(legacy = true)
        assertTrue(state.readOnly)
        assertFalse(state.showComposer)
    }

    @Test fun `dsh session keeps the composer`() {
        val state = chatScreenState(legacy = false)
        assertFalse(state.readOnly)
        assertTrue(state.showComposer)
    }
}
