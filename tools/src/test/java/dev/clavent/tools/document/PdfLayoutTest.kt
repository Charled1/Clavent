package dev.clavent.tools.document

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Pure PDF layout: wrapping, pagination, page breaks, bullets and repeating table headers. */
class PdfLayoutTest {
    private fun textsOf(page: PdfPage): List<String> {
        return page.ops.filterIsInstance<PdfOp.DrawText>().map { it.text }
    }

    @Test fun `title heads the first page`() {
        val spec = DocumentSpec("pdf", "Rapor Başlığı", listOf(DocBlock.Paragraph("içerik")))
        val pages = PdfLayout.plan(spec)
        assertEquals("Rapor Başlığı", textsOf(pages.first()).first())
    }

    @Test fun `page break starts a new page`() {
        val spec =
            DocumentSpec(
                "pdf",
                null,
                listOf(DocBlock.Paragraph("birinci"), DocBlock.PageBreak, DocBlock.Paragraph("ikinci")),
            )
        val pages = PdfLayout.plan(spec)
        assertEquals(2, pages.size)
        assertTrue(textsOf(pages[0]).contains("birinci"))
        assertTrue(textsOf(pages[1]).contains("ikinci"))
    }

    @Test fun `a long paragraph wraps across lines and pages`() {
        val spec = DocumentSpec("pdf", null, listOf(DocBlock.Paragraph("kelime ".repeat(600))))
        val pages = PdfLayout.plan(spec)
        assertTrue("flows to a second page", pages.size >= 2)
        assertTrue("wraps into many lines", textsOf(pages.first()).size > 10)
    }

    @Test fun `a long table repeats its header on the next page`() {
        val rows = (1..60).map { listOf(DocCell.Text("satır"), DocCell.Number(it.toDouble())) }
        val spec =
            DocumentSpec(
                "pdf",
                null,
                listOf(DocBlock.Table(listOf(DocCell.Text("H1"), DocCell.Text("H2")), rows)),
            )
        val pages = PdfLayout.plan(spec)
        assertTrue("table spans pages", pages.size >= 2)
        assertTrue("header repeated", textsOf(pages[1]).contains("H1"))
    }

    @Test fun `bullets carry the marker on the first line`() {
        val spec = DocumentSpec("pdf", null, listOf(DocBlock.Bullet("madde metni burada")))
        val line = textsOf(PdfLayout.plan(spec).single()).first()
        assertTrue(line.startsWith("\u2022 "))
    }

    @Test fun `wrap hard-splits overlong words`() {
        val lines = PdfLayout.wrap("a".repeat(300), 100f, 10f, bold = false)
        assertTrue("several chunks", lines.size > 3)
        assertTrue("every chunk fits the estimate", lines.all { it.length <= 20 })
    }
}
