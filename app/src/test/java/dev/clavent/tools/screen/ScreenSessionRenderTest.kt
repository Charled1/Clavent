package dev.clavent.tools.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * M-11: an app whose accessibility tree comes back empty three reads in a row almost certainly draws
 * its own UI; the read must say so and point at screen_ocr/screen_capture instead of looking broken.
 */
class ScreenSessionRenderTest {
    private val session = ScreenSession { null }

    private fun emptyRead(blindReads: Int) = ScreenSession.Read(null, emptyList(), emptyList(), emptyList(), 0, 1, blindReads)

    @Test fun `few empty reads stay generic`() {
        val out = session.render(emptyRead(1), 6000)
        assertTrue("try screen_capture" in out)
        assertFalse("screen_ocr" in out)
    }

    @Test fun `three blind reads diagnose a custom-drawn UI`() {
        val out = session.render(emptyRead(3), 6000)
        assertTrue("screen_ocr" in out)
        assertTrue("screen_capture" in out)
        assertTrue("draw its own UI" in out)
    }

    @Test fun `a lone useless node is also blind after three reads`() {
        // The on-device case that prompted this (Royal Match, Unity): the tree is not empty, it returns
        // exactly one SurfaceView with no text and no actions — just as blind as an empty tree.
        val surface = UiNode("android.view.SurfaceView", null, null, null, null, 0, 0, 100, 100, focused = true)
        val read = ScreenSession.Read("com.dreamgames.royalmatch", listOf("e1"), listOf(surface), emptyList(), 0, 1, blindReads = 3)
        val out = session.render(read, 6000)
        assertTrue("draw its own UI" in out)
        assertTrue("screen_ocr" in out)
    }

    @Test fun `a node read is never diagnosed`() {
        val node = UiNode("android.widget.Button", "OK", null, null, null, 0, 0, 10, 10)
        val read = ScreenSession.Read("com.x", listOf("1"), listOf(node), emptyList(), 0, 1, blindReads = 0)
        assertFalse("draw its own UI" in session.render(read, 6000))
    }
}
