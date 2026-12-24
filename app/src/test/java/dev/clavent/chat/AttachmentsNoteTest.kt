package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentsNoteTest {
    @Test fun noteUsesTheDshPath() {
        val item =
            Attachment(
                "a.pdf",
                "/data/user/0/dev.clavent/files/home/uploads/a.pdf",
                null,
            )
        assertTrue(Attachments.note(listOf(item)).contains(item.dshPath))
    }

    @Test fun emptyListHasNoNote() {
        assertEquals("", Attachments.note(emptyList()))
    }
}
