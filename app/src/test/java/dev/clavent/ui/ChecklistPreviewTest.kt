package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ChecklistPreviewTest {
    @Test fun `check marks become a state and the markdown marks disappear`() {
        val lines = checklistLines("# Yolculuk\n- [x] Bilet\n- [ ] Pasaport\n[X] Şarj\n\n* Not")
        assertEquals(
            listOf(
                ChecklistLine("Yolculuk", null),
                ChecklistLine("Bilet", true),
                ChecklistLine("Pasaport", false),
                ChecklistLine("Şarj", true),
                ChecklistLine("Not", null),
            ),
            lines,
        )
        assertEquals(2 to 3, checklistProgress(lines))
    }

    @Test fun `a list of plain lines has no progress`() {
        assertNull(checklistProgress(checklistLines("süt\nekmek")))
        assertNull(checklistProgress(checklistLines("")))
    }
}
