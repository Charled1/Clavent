package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** B1: before/after screen-tree diffs keep action results small (ADR-0056). */
class ScreenDiffTest {
    private fun node(
        text: String?,
        top: Int = 0,
        clickable: Boolean = true,
        checkable: Boolean = false,
        checked: Boolean = false,
        enabled: Boolean = true,
        password: Boolean = false,
        editable: Boolean = false,
    ) = UiNode(
        if (password) "android.widget.EditText" else "android.widget.Button",
        text,
        null,
        null,
        null,
        0,
        top,
        100,
        top + 50,
        clickable = clickable,
        editable = editable,
        checkable = checkable,
        checked = checked,
        enabled = enabled,
        password = password,
    )

    private fun render(
        beforeIds: List<String>,
        beforeNodes: List<UiNode>,
        afterIds: List<String>,
        afterNodes: List<UiNode>,
        maxChars: Int = 6_000,
    ) = ScreenDiff.render(
        packageName = "com.x",
        appLabel = "X",
        readNumber = 2,
        beforeIds = beforeIds,
        beforeNodes = beforeNodes,
        afterIds = afterIds,
        afterNodes = afterNodes,
        maxChars = maxChars,
    )

    @Test fun `unchanged screens diff to nothing`() {
        val nodes = listOf(node("A"), node("B", top = 60))
        val ids = listOf("e1", "e2")
        val diff = ScreenDiff.diff(ids, nodes, ids, nodes)
        assertTrue(diff.added.isEmpty())
        assertTrue(diff.removed.isEmpty())
        assertTrue(diff.changed.isEmpty())

        val rendered = render(ids, nodes, ids, nodes)
        assertEquals(0, rendered.totalChanges)
        assertTrue(rendered.text, rendered.text.contains("changes +0 ~0 -0"))
        assertTrue(rendered.text, rendered.text.contains("(no element changes)"))
        assertFalse(rendered.text, rendered.text.contains("<untrusted"))
    }

    @Test fun `same id with new flags is a change`() {
        val before = listOf(node("A"), node("B", top = 60, checkable = true, checked = false))
        val after = listOf(node("A"), node("B", top = 60, checkable = true, checked = true))
        val ids = listOf("e1", "e2")
        val diff = ScreenDiff.diff(ids, before, ids, after)
        assertEquals(listOf(1), diff.changed)
        assertTrue(diff.added.isEmpty())
        assertTrue(diff.removed.isEmpty())

        val rendered = render(ids, before, ids, after)
        assertTrue(rendered.text, rendered.text.contains("~ [e2]"))
        assertTrue(rendered.text, rendered.text.contains("{click,checked}"))
    }

    @Test fun `new id is added and missing id is removed`() {
        val before = listOf(node("A"), node("Old", top = 60))
        val after = listOf(node("A"), node("New", top = 60))
        val diff = ScreenDiff.diff(listOf("e1", "e2"), before, listOf("e1", "e3"), after)
        assertEquals(listOf(1), diff.added)
        assertEquals(listOf(1), diff.removed)
        assertTrue(diff.changed.isEmpty())

        val rendered = render(listOf("e1", "e2"), before, listOf("e1", "e3"), after)
        assertTrue(rendered.text, rendered.text.contains("+ [e3]"))
        assertTrue(rendered.text, rendered.text.contains("- [e2]"))
    }

    @Test fun `duplicate ids pair by occurrence`() {
        val before = listOf(node("A"), node("B", top = 60, checkable = true))
        val after = listOf(node("A"), node("B", top = 60, checkable = true, checked = true))
        val ids = listOf("e1", "e1")
        assertEquals(listOf(1), ScreenDiff.diff(ids, before, ids, after).changed)
    }

    @Test fun `rendering is capped with a more-changes note`() {
        val after = (0 until 10).map { node("Item$it", top = it * 60) }
        val ids = after.indices.map { "e${it + 1}" }
        val rendered = render(emptyList(), emptyList(), ids, after, maxChars = 180)
        assertEquals(10, rendered.totalChanges)
        assertTrue(rendered.text, rendered.text.contains("more changes; call screen_read"))
        assertFalse(rendered.text, rendered.text.contains("[e10]"))
    }

    @Test fun `mostly unchanged screen renders far smaller than the full screen`() {
        val before = (0 until 100).map { node("Item$it", top = it * 60, checkable = true) }
        val after = before.mapIndexed { index, n -> if (index == 50) n.copy(checked = true) else n }
        val ids = before.indices.map { "e${it + 1}" }
        val full =
            ScreenSession { null }.render(
                ScreenSession.Read("com.x", ids, after, emptyList(), 1, 2),
                6000,
            )
        val rendered = render(ids, before, ids, after)
        assertEquals(1, rendered.totalChanges)
        assertTrue(
            "diff ${rendered.text.length} chars vs full ${full.length} chars",
            rendered.text.length < full.length / 4,
        )
    }

    @Test fun `password values stay masked in changed lines`() {
        val before = node("secret123", password = true, editable = true)
        val after = before.copy(enabled = false)
        val rendered = render(listOf("e1"), listOf(before), listOf("e1"), listOf(after))
        assertTrue(rendered.text, rendered.text.contains("~ [e1]"))
        assertTrue(rendered.text, rendered.text.contains("••••"))
        assertFalse(rendered.text, rendered.text.contains("secret123"))
    }
}
