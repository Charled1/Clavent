package dev.clavent.ui

import org.junit.Assert.*
import org.junit.Test

class ListDayTest {
    @Test fun onlyTheTappedDuplicateChanges() {
        val text = "# Market\r\n\r\n- [ ] Süt\r\n* [X] Süt"
        assertEquals(text.replace("[X]", "[ ]"), toggleLine(text, 2))
        assertEquals(text, toggleLine(text, 0))
    }

    @Test fun plainListsRemainOpen() {
        assertFalse(listDone("Bir\nİki"))
        assertFalse(listDone("- [x] Süt\n- [ ] Su"))
        assertTrue(listDone("- [x] Süt"))
    }

    @Test fun addDoesNotTruncate() {
        assertEquals("Süt\n- [ ] Su", appendItem("Süt", " Su "))
        assertNull(appendItem("a".repeat(12000), "Su"))
        assertNull(appendItem("Süt", " "))
    }
}
