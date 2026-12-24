package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenSessionVisualTest {
    private fun read(
        fingerprint: Int,
        number: Int = 1,
    ) = ScreenSession.Read("com.x", emptyList(), emptyList(), emptyList(), fingerprint, number)

    @Test fun visualLabelsAreReusedOnlyForTheSameScreenAndShortTime() {
        val session = ScreenSession { null }
        val first = read(10)
        session.recordVisual(first, listOf(OcrLine("Gönder", 50, 60)), now = 1_000)
        assertEquals("Gönder", session.visualFor(read(10), now = 2_000)?.lines?.single()?.text)
        assertNull(session.visualFor(read(11), now = 2_000))
        assertNull(session.visualFor(read(10, 2), now = 1_000 + ScreenSession.VISUAL_TTL_MS + 1))
    }

    @Test fun captureInvalidatesOlderOcrLabels() {
        val session = ScreenSession { null }
        val first = read(10)
        session.recordVisual(first, listOf(OcrLine("Gönder", 50, 60)), now = 1_000)
        session.recordVisual(first, emptyList(), now = 1_100)
        assertEquals(emptyList<OcrLine>(), session.visualFor(first, now = 1_200)?.lines)
    }
}
