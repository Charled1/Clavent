package dev.clavent.tools.screen

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.file.Files

class UploadPathTest {
    @get:Rule val tmp = TemporaryFolder()

    private val uploads by lazy { tmp.newFolder("home", "uploads") }
    private val receipt by lazy { File(uploads, "fis.jpg").apply { writeText("img") } }

    @Test fun acceptsFileInsideUploads() {
        assertEquals(receipt.canonicalFile, UploadPath.resolve(receipt.path, listOf(uploads)))
    }

    @Test fun guestAliasMapsToTheHostUploads() {
        receipt
        val got = UploadPath.resolve("/root/uploads/fis.jpg", listOf(uploads), mapOf("/root/uploads/" to uploads))
        assertEquals(receipt.canonicalFile, got)
    }

    @Test fun rejectsPathsOutsideUploads() {
        receipt
        val secret = tmp.newFile("secret.txt").apply { writeText("s") }
        assertNull(UploadPath.resolve(File(uploads, "../../secret.txt").path, listOf(uploads)))
        assertNull(UploadPath.resolve(secret.absolutePath, listOf(uploads)))
        assertNull(UploadPath.resolve("/root/uploads/../../secret.txt", listOf(uploads), mapOf("/root/uploads/" to uploads)))
        val link = File(uploads, "link.txt")
        val linked = runCatching { Files.createSymbolicLink(link.toPath(), secret.toPath()) }.isSuccess
        if (linked) assertNull(UploadPath.resolve(link.path, listOf(uploads)))
    }

    @Test fun rejectsMissingFile() {
        assertNull(UploadPath.resolve(File(uploads, "yok.jpg").path, listOf(uploads)))
    }
}
