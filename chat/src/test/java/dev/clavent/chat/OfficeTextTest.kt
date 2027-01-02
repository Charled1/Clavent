package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class OfficeTextTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun zip(
        name: String,
        vararg files: Pair<String, String>,
    ): File =
        File(tmp.root, name).also { f ->
            ZipOutputStream(f.outputStream()).use { z ->
                files.forEach { (n, text) ->
                    z.putNextEntry(ZipEntry(n))
                    z.write(text.toByteArray())
                    z.closeEntry()
                }
            }
        }

    @Test fun `a Word file gives its paragraphs`() {
        val f =
            zip(
                "a.docx",
                "word/document.xml" to """<w:document><w:p><w:r><w:t>Kira &amp; aidat</w:t></w:r><w:tab/><w:r><w:t xml:space="preserve"> 5 &lt; 6</w:t></w:r></w:p><w:p><w:instrText>GIZLI</w:instrText><w:r><w:t>son&#231;</w:t></w:r></w:p></w:document>""",
            )
        assertEquals("Kira & aidat\t 5 < 6\nsonç", OfficeText.read(f))
    }

    @Test fun `an Excel sheet keeps each value with its cell`() {
        val f =
            zip(
                "b.xlsx",
                "xl/workbook.xml" to """<workbook><sheets><sheet name="Ocak" sheetId="1"/></sheets></workbook>""",
                "xl/sharedStrings.xml" to "<sst><si><t>Market</t></si><si><r><t>Ki</t></r><r><t>ra</t></r></si></sst>",
                "xl/worksheets/sheet1.xml" to """<worksheet><row r="1"><c r="A1" t="s"><v>1</v></c><c r="B1"/><c r="C1"><f>SUM(1)</f><v>1200.5</v></c></row><row r="2"><c r="A2" t="inlineStr"><is><t>not</t></is></c></row></worksheet>""",
            )
        val text = OfficeText.read(f).orEmpty()
        assertTrue(text, text.startsWith("Sheet Ocak:"))
        assertTrue(text, "A1=Kira\tC1=1200.5" in text && "A2=not" in text)
        assertFalse("the formula is not a value", "SUM" in text)
    }

    @Test fun `slides come in their order`() {
        val s = { t: String -> "<p:sld><a:p><a:r><a:t>$t</a:t></a:r></a:p></p:sld>" }
        val f = zip("c.pptx", "ppt/presentation.xml" to "<x/>", "ppt/slides/slide10.xml" to s("on"), "ppt/slides/slide2.xml" to s("iki"))
        assertEquals("Slide 2:\niki\n\n\nSlide 10:\non", OfficeText.read(f))
    }

    @Test fun `a damaged file gives nothing, an archive its names`() {
        assertNull(OfficeText.read(File(tmp.root, "d.docx").apply { writeText("not a zip") }))
        assertEquals("k/not.txt (3 bytes)", OfficeText.listing(zip("e.zip", "k/not.txt" to "abc")))
    }

    @Test fun `a file is known by its name, else by its first bytes`() {
        assertEquals(SentKind.VIDEO, SentKind.ofName("Tatil.MP4"))
        assertEquals(SentKind.TEXT, SentKind.of(File(tmp.root, "liste").apply { writeText("süt, ekmek") }))
        assertEquals("a letter cut at the end", SentKind.TEXT, SentKind.of(File(tmp.root, "uzun.log").apply { writeText("a" + "ş".repeat(9_000)) }))
        assertEquals(SentKind.UNKNOWN, SentKind.of(File(tmp.root, "x.bin").apply { writeBytes(byteArrayOf(1, 0, 2)) }))
        assertEquals("mp4", SentKind.ending("video/mp4"))
        assertEquals("mov", SentKind.ending("video/quicktime"))
        assertNull(SentKind.ending("text/plain"))
    }
}
