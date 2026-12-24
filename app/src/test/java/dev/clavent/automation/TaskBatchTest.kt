package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskBatchTest {
    @Test fun parsesOneItemPerNonBlankLineAndBoundsCount() {
        val draft = BatchDraft("Batch", "Do {item}", (1..60).joinToString("\n") { "item $it" })
        assertEquals(50, draft.items().size)
        assertEquals("item 1", draft.items().first())
        assertEquals("item 50", draft.items().last())
        assertTrue(draft.valid())
    }

    @Test fun rejectsBlankOversizedAndMissingInputs() {
        assertFalse(BatchDraft("", "p", "a").valid())
        assertFalse(BatchDraft("n", "", "a").valid())
        assertFalse(BatchDraft("n", "p", " \n ").valid())
        assertFalse(BatchDraft("n", "p", "x".repeat(BatchLimits.MAX_ITEM_CHARS + 1)).valid())
        assertFalse(BatchDraft("n", "x".repeat(BatchLimits.MAX_PROMPT_CHARS + 1), "a").valid())
    }

    @Test fun replacesEveryPlaceholderOrAppendsTheItem() {
        assertEquals("a / a", buildBatchPrompt("{item} / {item}", "a"))
        assertEquals("prompt\n\nitem", buildBatchPrompt("prompt", "item"))
    }
}
