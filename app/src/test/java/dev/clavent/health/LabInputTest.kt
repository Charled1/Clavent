package dev.clavent.health

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Orion t2: a lab sheet may be a chat upload or a file in shared storage (/sdcard/Download), a photo or a PDF. */
class LabInputTest {
    @Test
    fun `pictures and PDFs are read, other files are not`() {
        assertEquals(LabInput.Kind.IMAGE, LabInput.kind(File("a/Tahlil.JPG")))
        assertEquals(LabInput.Kind.IMAGE, LabInput.kind(File("a/x.webp")))
        assertEquals(LabInput.Kind.PDF, LabInput.kind(File("/sdcard/Download/Tahlil Sonuçları.pdf")))
        assertNull(LabInput.kind(File("a/notes.txt")))
    }

    @Test
    fun `a chat upload wins, then shared storage, else refused`() {
        val up = File("up/lab.jpg")
        val sd = File("sd/Download/lab.pdf")
        val upload = { p: String -> up.takeIf { p == "/root/uploads/lab.jpg" } }
        val shared = { p: String -> sd.takeIf { p.startsWith("/sdcard/") } }
        assertEquals(up, LabInput.locate("/root/uploads/lab.jpg", upload, shared))
        assertEquals(sd, LabInput.locate("/sdcard/Download/lab.pdf", upload, shared))
        assertNull(LabInput.locate("/data/data/x", upload, shared))
    }
}
