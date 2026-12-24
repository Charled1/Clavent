package dev.clavent.quick

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * OpenCode audit P0.1: Vadeli's "ask" opened the quick sheet on top of the old "hello" chat with "Futures:" typed in.
 * A prompt from another screen starts its own chat when the open one has content (a busy chat keeps running in the
 * background); the bubble, tile and text selection keep the open chat.
 */
class QuickEntryTest {
    @Test
    fun `a screen prompt over a chat with content opens a fresh chat`() {
        assertTrue(opensFreshChat(prompt = "Futures: ", chatHasItems = true, restored = false))
    }

    @Test
    fun `an empty chat is reused`() {
        assertFalse(opensFreshChat(prompt = "Futures: ", chatHasItems = false, restored = false))
    }

    @Test
    fun `the bubble and selected text keep the open chat`() {
        assertFalse(opensFreshChat(prompt = null, chatHasItems = true, restored = false))
        assertFalse(opensFreshChat(prompt = "  ", chatHasItems = true, restored = false))
    }

    @Test
    fun `a recreated sheet does not open another chat`() {
        assertFalse(opensFreshChat(prompt = "Futures: ", chatHasItems = true, restored = true))
    }
}
