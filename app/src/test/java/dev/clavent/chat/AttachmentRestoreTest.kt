package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * OpenCode audit P0.3: when the activity was recreated behind the photo/file picker, the typed text came back
 * (saveable) but the attachments did not. Only their names are saved (images inline would overflow the Bundle);
 * they are re-read from the uploads folder. A saved name is data from a Bundle: only a plain file name in that
 * folder is accepted.
 */
class AttachmentRestoreTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test
    fun `saved names come back as files in the uploads folder`() {
        val uploads = tmp.newFolder("uploads")
        File(uploads, "photo.jpg").writeText("x")
        File(uploads, "notes.txt").writeText("y")
        assertEquals(
            listOf(File(uploads, "photo.jpg"), File(uploads, "notes.txt")),
            Attachments.restorable(listOf("photo.jpg", "notes.txt"), uploads),
        )
    }

    @Test
    fun `gone, unsafe or foreign names are dropped`() {
        val uploads = tmp.newFolder("uploads")
        File(tmp.root, "secret.txt").writeText("s")
        assertEquals(
            emptyList<File>(),
            Attachments.restorable(listOf("missing.jpg", "../secret.txt", "a/b.txt", "", ".."), uploads),
        )
    }

    @Test
    fun `an image is recognised by its name for the inline copy`() {
        assertEquals("image/jpeg", Attachments.imageMime("photo.JPG"))
        assertEquals("image/png", Attachments.imageMime("shot.png"))
        assertNull(Attachments.imageMime("notes.txt"))
    }
}
