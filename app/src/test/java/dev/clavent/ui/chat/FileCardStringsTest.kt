package dev.clavent.ui.chat

import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Stitch 40: every string and plural the file cards show exists in English and Turkish. */
class FileCardStringsTest {
    private val en =
        File("src/main/res/values/strings_chat.xml").readText(
            Charsets.UTF_8,
        )
    private val tr =
        File("src/main/res/values-tr/strings_chat.xml").readText(
            Charsets.UTF_8,
        )

    private fun line(
        xml: String,
        name: String,
    ): String? = xml.lines().firstOrNull { it.contains("name=\"$name\"") }

    @Test fun `file card strings and plurals exist in both languages`() {
        val strings =
            listOf(
                "file_open",
                "file_share",
                "file_tap_to_play",
                "file_view_contents",
                "file_contents_title",
                "file_contents_empty",
                "file_contents_error",
                "file_pdf_label",
            )
        strings.forEach { name ->
            assertTrue("missing EN $name", line(en, name) != null)
            assertTrue("missing TR $name", line(tr, name) != null)
        }
        listOf("file_pages", "file_count").forEach { name ->
            assertTrue("missing EN plural $name", line(en, name) != null)
            assertTrue("missing TR plural $name", line(tr, name) != null)
        }
    }

    @Test fun `turkish labels match the mockup words`() {
        assertTrue(line(tr, "file_open")!!.contains("Aç"))
        assertTrue(line(tr, "file_share")!!.contains("Paylaş"))
        assertTrue(line(tr, "file_view_contents")!!.contains("İçeriği gör"))
        assertTrue(tr.contains("%1\$d sayfa"))
        assertTrue(tr.contains("%1\$d dosya"))
    }
}
