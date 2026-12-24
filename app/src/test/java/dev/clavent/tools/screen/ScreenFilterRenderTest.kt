package dev.clavent.tools.screen

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** D1: hidden elements leave the render, ids stay, a footer says how to see them (plan 2026-11-27-decision-model Task 4). */
class ScreenFilterRenderTest {
    private val nodes = (0 until 4).map { UiNode("android.widget.TextView", "item $it", null, viewId = null, left = 0, top = it * 10, right = 100, bottom = it * 10 + 9) }
    private val read = ScreenSession.Read("com.example", listOf("e1", "e2", "e3", "e4"), nodes, emptyList(), 1, 1)
    private val session = ScreenSession { "Example" }

    @Test
    fun `hidden nodes leave the render with a footer`() {
        val out = session.render(read, 6000, hidden = setOf(1, 2))
        assertTrue(out.contains("[e1] TextView \"item 0\""))
        assertTrue(out.contains("[e4] TextView \"item 3\""))
        assertFalse(out.contains("item 1"))
        assertFalse(out.contains("item 2"))
        assertTrue(out.contains("… (2 elements hidden as unrelated to the request; screen_read full=true shows all)"))
    }

    @Test
    fun `no footer when nothing is hidden`() {
        val out = session.render(read, 6000)
        assertTrue(out.contains("item 1"))
        assertFalse(out.contains("hidden"))
    }
}
