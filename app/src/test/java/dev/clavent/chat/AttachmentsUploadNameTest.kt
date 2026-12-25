package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttachmentsUploadNameTest {
    @Test fun `a picture shared without an ending gets the one of its type`() {
        assertEquals("1000363310.jpg", Attachments.uploadName("1000363310", "image/jpeg"))
        assertEquals("ekran.png", Attachments.uploadName("ekran", "image/png"))
        assertEquals("foto.jpg", Attachments.uploadName("foto.jpg", "image/jpeg"))
    }

    @Test fun `a long name keeps its ending`() {
        val kept = Attachments.uploadName("a".repeat(120) + ".jpg", "image/jpeg")
        assertTrue(kept, kept.endsWith(".jpg") && kept.length <= 80)
    }

    @Test fun `other files keep their own name and never gain a folder`() {
        assertEquals("fatura.pdf", Attachments.uploadName("fatura.pdf", "application/pdf"))
        assertEquals("notlar", Attachments.uploadName("notlar", ""))
        assertTrue('/' !in Attachments.uploadName("../../x/y.jpg", "image/jpeg"))
        assertEquals("resim", Attachments.uploadName("resim", "image/x-odd/../a"))
    }
}
