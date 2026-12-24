package dev.clavent.tools.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** B1: conservative screenshot dedup ledger in [ScreenSession] (ADR-0056). */
class ScreenCaptureDedupTest {
    private fun read(
        pkg: String = "com.x",
        fingerprint: Int = 42,
        displayId: Int = 0,
    ): ScreenSession.Read {
        val node = UiNode("android.widget.Button", "OK", null, null, null, 0, 0, 10, 10, clickable = true)
        return ScreenSession.Read(pkg, listOf("e1"), listOf(node), emptyList(), fingerprint, 1, 0, displayId)
    }

    private fun hash(gray: Int): PerceptualHash.Hash {
        val argb = (0xFF shl 24) or (gray shl 16) or (gray shl 8) or gray
        return PerceptualHash.fromPixels(IntArray(64 * 64) { argb }, 64, 64)
    }

    @Test fun `first capture is never a duplicate and identical repeat within the window is`() {
        val session = ScreenSession { null }
        val first = hash(120)
        assertFalse(session.captureUnchanged(read(), first, now = 1_000))
        session.recordCapture(read(), first, now = 1_000)
        assertTrue(session.captureUnchanged(read(), hash(120), now = 2_000))
    }

    @Test fun `different fingerprint package or display is not a duplicate`() {
        val session = ScreenSession { null }
        session.recordCapture(read(), hash(120), now = 1_000)
        assertFalse(session.captureUnchanged(read(fingerprint = 43), hash(120), now = 2_000))
        assertFalse(session.captureUnchanged(read(pkg = "com.y"), hash(120), now = 2_000))
        assertFalse(session.captureUnchanged(read(displayId = 7), hash(120), now = 2_000))
    }

    @Test fun `perceptually different image is not a duplicate`() {
        val session = ScreenSession { null }
        session.recordCapture(read(), hash(120), now = 1_000)
        assertFalse(session.captureUnchanged(read(), hash(240), now = 2_000))
    }

    @Test fun `window expires after sixty seconds`() {
        val session = ScreenSession { null }
        session.recordCapture(read(), hash(120), now = 1_000)
        assertTrue(session.captureUnchanged(read(), hash(120), now = 1_000 + ScreenSession.CAPTURE_DEDUP_TTL_MS))
        assertFalse(session.captureUnchanged(read(), hash(120), now = 1_000 + ScreenSession.CAPTURE_DEDUP_TTL_MS + 1))
    }
}
