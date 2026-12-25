package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** User 2026-12-22: "there are many alarms, it could not count them". Pages of one list become one list, each row once. */
class ListRowsTest {
    private fun row(
        text: String,
        index: Int? = null,
        top: Boolean = false,
        bottom: Boolean = false,
    ) = ListRow(index, listOf(text), top, bottom)

    private fun page(
        vararg rows: ListRow,
        back: Boolean = false,
        forward: Boolean = false,
    ) = ListPage("app", rows.toList(), back, forward)

    @Test fun `rows seen twice while scrolling are kept once`() {
        val l = ListRows()
        assertTrue(l.add(page(row("a"), row("b"), row("c"), forward = true)))
        assertTrue(l.add(page(row("b"), row("c"), row("d"), back = true)))
        assertEquals(listOf("a", "b", "c", "d"), l.rows)
        assertFalse(l.gap)
    }

    @Test fun `two alarms that look the same both count`() {
        val l = ListRows()
        l.add(page(row("07:15 off"), row("07:15 on"), row("07:15 off"), forward = true))
        l.add(page(row("07:15 off"), row("07:20 on"), back = true))
        assertEquals(listOf("07:15 off", "07:15 on", "07:15 off", "07:20 on"), l.rows)
    }

    @Test fun `positions given by the list decide when it has them`() {
        val l = ListRows()
        l.add(page(row("x", 0), row("x", 1), forward = true))
        l.add(page(row("x", 1), row("x", 2), row("x", 3), back = true))
        assertEquals(4, l.rows.size)
        assertFalse(l.gap)
    }

    @Test fun `a row cut by the edge is completed by the next page`() {
        val l = ListRows()
        l.add(page(row("a", 0), row("07:20", 1, bottom = true), forward = true))
        l.add(page(ListRow(1, listOf("Weekdays", "on"), true, false), row("b", 2), back = true))
        assertEquals(listOf("a", "07:20 · Weekdays · on", "b"), l.rows)
    }

    @Test fun `without positions a cut row waits for the page that shows it whole`() {
        val l = ListRows()
        l.add(page(row("a"), row("b"), row("c half", bottom = true), forward = true))
        l.add(page(row("a half", top = true), row("b"), row("c whole"), back = true))
        assertEquals(listOf("a", "b", "c whole"), l.rows)
        assertFalse(l.gap)
    }

    @Test fun `a jump over rows is told, not hidden`() {
        val plain = ListRows()
        plain.add(page(row("a"), forward = true))
        plain.add(page(row("z"), back = true))
        assertTrue(plain.gap)
        val placed = ListRows()
        placed.add(page(row("a", 0), forward = true))
        placed.add(page(row("z", 5), back = true))
        assertTrue(placed.gap)
    }

    @Test fun `a page with nothing new says so and empty rows are left out`() {
        val l = ListRows()
        l.add(page(row("a"), row(" ")))
        assertFalse(l.add(page(row("a"), row(" "))))
        assertEquals(listOf("a"), l.rows)
    }

    private fun area(
        size: Int,
        parent: Int? = null,
        sideways: Boolean = false,
    ) = ListPick.Area(size, parent, sideways)

    @Test fun `the list inside a pager is read, not the pager`() {
        assertEquals(1, ListPick.choose(listOf(area(1000), area(900, parent = 0))))
        assertEquals(0, ListPick.choose(listOf(area(1000), area(100, parent = 0))))
    }

    @Test fun `the largest list wins and a sideways strip never does`() {
        assertEquals(1, ListPick.choose(listOf(area(300), area(700))))
        assertEquals(1, ListPick.choose(listOf(area(900, sideways = true), area(400))))
        assertNull(ListPick.choose(listOf(area(900, sideways = true))))
        assertNull(ListPick.choose(emptyList()))
    }
}
