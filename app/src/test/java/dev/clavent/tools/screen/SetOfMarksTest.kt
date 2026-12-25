package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** B1: set-of-marks geometry for marked screenshots (ADR-0056). */
class SetOfMarksTest {
    private fun node(
        text: String? = null,
        left: Int = 0,
        top: Int = 0,
        right: Int = 100,
        bottom: Int = top + 100,
        clickable: Boolean = false,
        editable: Boolean = false,
        scrollable: Boolean = false,
    ) = UiNode(
        "android.widget.Button",
        text,
        null,
        null,
        null,
        left,
        top,
        right,
        bottom,
        clickable = clickable,
        editable = editable,
        scrollable = scrollable,
    )

    private fun marks(
        ids: List<String>,
        nodes: List<UiNode>,
        regionLeft: Int = 0,
        regionTop: Int = 0,
        scale: Float = 1f,
        maxMarks: Int = 60,
    ) = SetOfMarks.marks(
        ids = ids,
        nodes = nodes,
        regionLeft = regionLeft,
        regionTop = regionTop,
        scaleX = scale,
        scaleY = scale,
        imageWidth = 500,
        imageHeight = 500,
        maxMarks = maxMarks,
    )

    @Test fun `maps screen boxes into image coordinates with region offset and scale`() {
        val result =
            marks(
                ids = listOf("e7"),
                nodes = listOf(node(left = 100, top = 200, right = 300, bottom = 400, clickable = true)),
                regionLeft = 50,
                regionTop = 100,
                scale = 0.5f,
            )
        assertEquals(1, result.size)
        val mark = result.single()
        assertEquals("e7", mark.id)
        assertEquals(25f, mark.left, 0.01f)
        assertEquals(50f, mark.top, 0.01f)
        assertEquals(125f, mark.right, 0.01f)
        assertEquals(150f, mark.bottom, 0.01f)
        assertEquals(25f, mark.labelX, 0.01f)
        assertEquals(50f, mark.labelY, 0.01f)
    }

    @Test fun `only actionable elements are marked`() {
        val result =
            marks(
                ids = listOf("e1", "e2", "e3"),
                nodes =
                    listOf(
                        node(text = "plain label"),
                        node(top = 120, clickable = true),
                        node(top = 240, editable = true),
                    ),
            )
        assertEquals(listOf("e2", "e3"), result.map { it.id })
    }

    @Test fun `boxes outside the region or clamping to a sliver are skipped`() {
        val result =
            marks(
                ids = listOf("e1", "e2", "e3"),
                nodes =
                    listOf(
                        node(left = 0, right = 40, clickable = true),
                        // 2px sliver at scale 1; the one above is entirely left of the region
                        node(left = 48, right = 52, top = 120, clickable = true),
                        node(left = 60, right = 200, top = 240, clickable = true),
                    ),
                regionLeft = 50,
            )
        assertEquals(listOf("e3"), result.map { it.id })
    }

    @Test fun `identical boxes are marked once and the count is capped`() {
        val nodes =
            listOf(
                node(clickable = true),
                node(clickable = true),
                node(top = 200, clickable = true),
                node(top = 300, clickable = true),
            )
        val result = marks(ids = listOf("e1", "e2", "e3", "e4"), nodes = nodes, maxMarks = 2)
        assertEquals(listOf("e1", "e3"), result.map { it.id })
    }

    @Test fun `mismatched ids and nodes are rejected`() {
        assertThrows(IllegalArgumentException::class.java) {
            marks(ids = listOf("e1"), nodes = emptyList())
        }
        assertTrue(marks(ids = emptyList(), nodes = emptyList()).isEmpty())
    }
}
