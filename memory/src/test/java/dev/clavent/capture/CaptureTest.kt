package dev.clavent.capture

import dev.clavent.memory.R
import dev.clavent.memory.MemoryRejection
import org.junit.Assert.assertEquals
import org.junit.Test

/** D.15: selected text becomes checklist items and memory problems become words. */
class CaptureTest {
    @Test
    fun `lines become items and bullets are not doubled`() {
        val text = "Un\n\n- Şeker\n* Süt\n• Yumurta\n1. Tuz\n2) Maya\n- [ ] Tereyağı\n[x] Kakao\n   "
        assertEquals(
            listOf("- [ ] Un", "- [ ] Şeker", "- [ ] Süt", "- [ ] Yumurta", "- [ ] Tuz", "- [ ] Maya", "- [ ] Tereyağı", "- [ ] Kakao"),
            Capture.toChecklistLines(text),
        )
    }

    @Test
    fun `blank text gives no items`() {
        assertEquals(emptyList<String>(), Capture.toChecklistLines(" \n\t\n"))
    }

    @Test
    fun `items go to the end of the list`() {
        assertEquals("- [ ] A\n- [ ] B\n- [ ] C", Capture.appendToList("- [ ] A\n\n", listOf("- [ ] B", "- [ ] C")))
        assertEquals("- [ ] B", Capture.appendToList("", listOf("- [ ] B")))
    }

    @Test
    fun `memory rejections have their own text`() {
        assertEquals(R.string.capture_err_long, Capture.memoryProblem(MemoryRejection.TOO_LONG))
        assertEquals(R.string.capture_err_secret, Capture.memoryProblem(MemoryRejection.SECRET_LIKE))
        assertEquals(R.string.capture_err_full, Capture.memoryProblem(MemoryRejection.ITEM_LIMIT))
        assertEquals(R.string.capture_err_full, Capture.memoryProblem(MemoryRejection.TOTAL_LIMIT))
        assertEquals(R.string.capture_err_empty, Capture.memoryProblem(MemoryRejection.EMPTY))
        assertEquals(R.string.capture_err_unreadable, Capture.memoryProblem(MemoryRejection.UNREADABLE))
    }

    @Test
    fun `a new list is named after the first item without its checkbox`() {
        assertEquals("Un", Capture.newListTitle(listOf("- [ ] Un", "- [ ] Şeker")))
        assertEquals("a".repeat(40), Capture.newListTitle(listOf("- [ ] " + "a".repeat(90))))
    }
}
