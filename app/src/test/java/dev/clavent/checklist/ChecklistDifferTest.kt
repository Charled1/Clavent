package dev.clavent.checklist

import org.junit.Assert.assertEquals
import org.junit.Test

class ChecklistDifferTest {
    @Test fun showsAddedAndRemovedLines() {
        val diff = ChecklistDiffer.diff("milk\nbread", "milk\neggs")
        assertEquals(listOf("eggs"), diff.added)
        assertEquals(listOf("bread"), diff.removed)
    }

    @Test fun duplicateItemsAreCounted() {
        val diff = ChecklistDiffer.diff("a\na\na\nb", "a\nb\nb\nb")
        assertEquals(listOf("b", "b"), diff.added)
        assertEquals(listOf("a", "a"), diff.removed)
    }

    @Test fun unchangedTextHasNoDiff() {
        val diff = ChecklistDiffer.diff("same\nlines", "same\nlines")
        assertEquals(emptyList<String>(), diff.added)
        assertEquals(emptyList<String>(), diff.removed)
    }
}
