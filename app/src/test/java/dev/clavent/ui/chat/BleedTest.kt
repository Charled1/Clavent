package dev.clavent.ui.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * B.11d (emulator image 64): idea rows scrolled inside the chat list's side padding and were cut there, which looked
 * like a bug. They bleed through the padding to the screen edges.
 */
class BleedTest {
    @Test
    fun `a bleeding row is wider by the padding on both sides and starts left of it`() {
        assertEquals(1080 + 2 * 48, bleedWidth(maxWidth = 1080, bleedPx = 48))
        assertEquals(-48, bleedOffset(bleedPx = 48))
    }
}
