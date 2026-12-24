package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Attachment names come from untrusted content resolvers: sanitize and uniqueFile keep them safe on disk. */
class AttachmentsSanitizeTest {
    @Test fun `path separators cannot escape the uploads directory`() {
        assertEquals("etc_passwd", Attachments.sanitize("../etc/passwd"))
    }

    @Test fun `long names are capped at 80 characters`() {
        val sanitized = Attachments.sanitize("a".repeat(200))
        assertTrue(sanitized.length <= 80)
    }

    @Test fun `trim removes dots from the ends`() {
        val sanitized = Attachments.sanitize("-file.")
        assertFalse(sanitized.endsWith("."))
        // trim('.', '_') drops the trailing dot but leaves the leading dash: that is what the code guarantees.
        assertEquals("-file", sanitized)
    }

    @Test fun `empty and punctuation-only names fall back to dosya`() {
        assertEquals("dosya", Attachments.sanitize(""))
        assertEquals("dosya", Attachments.sanitize("???"))
    }

    @Test fun `uniqueFile does not reuse a name that already exists twice`() {
        val dir: File = Files.createTempDirectory("attachments-test").toFile()
        try {
            assertTrue(File(dir, "note.txt").createNewFile())
            val second = Attachments.uniqueFile(dir, "note.txt")
            assertTrue(second.createNewFile())
            val third = Attachments.uniqueFile(dir, "note.txt")
            assertNotEquals("note.txt", second.name)
            assertNotEquals(second.name, third.name)
        } finally {
            dir.deleteRecursively()
        }
    }
}
