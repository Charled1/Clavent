package dev.clavent.checklist

import dev.clavent.chat.ChatDraft
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DraftHandoffTest {
    @Test fun checklistReplyIsConsumedOnce() {
        val draft = ChecklistDraft()
        draft.offer("reply")
        assertEquals("reply", draft.take())
        assertNull(draft.take())
    }

    @Test fun chatDraftIsConsumedOnce() {
        val draft = ChatDraft()
        draft.offer("next\n\nchecklist")
        assertEquals("next\n\nchecklist", draft.take())
        assertNull(draft.take())
    }
}
