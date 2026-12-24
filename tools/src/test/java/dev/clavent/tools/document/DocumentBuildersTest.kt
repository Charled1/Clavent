package dev.clavent.tools.document

import dev.clavent.mcp.ToolArgumentException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.util.zip.ZipInputStream

/** Pure builders: XLSX/DOCX zip parts, escaping, numeric cells and the strict spec parser. */
class DocumentBuildersTest {
    private fun unzip(bytes: ByteArray): Map<String, String> {
        val parts = linkedMapOf<String, String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                parts[entry.name] = zip.readBytes().toString(Charsets.UTF_8)
                entry = zip.nextEntry
            }
        }
        return parts
    }

    private fun blocksOf(json: String): JsonArray {
        return Json.parseToJsonElement(json).jsonObject.getValue("blocks").jsonArray
    }

    @Test fun `xlsx holds the office parts, numeric cells and escaped turkish strings`() {
        val spec =
            DocumentSpec(
                "xlsx",
                "Satış [Şubat]",
                listOf(
                    DocBlock.Table(
                        headers = listOf(DocCell.Text("Ürün"), DocCell.Text("Adet")),
                        rows =
                            listOf(
                                listOf(DocCell.Text("Ödeme & Tahsilat <x> ğüşöçıİ"), DocCell.Number(42.0)),
                                listOf(DocCell.Text("Kalem"), DocCell.Number(12.5)),
                            ),
                    ),
                ),
            )
        val parts = unzip(XlsxBuilder.build(spec))
        for (required in listOf("[Content_Types].xml", "_rels/.rels", "xl/workbook.xml", "xl/worksheets/sheet1.xml")) {
            assertTrue("missing part $required", required in parts)
        }
        val sheet = parts.getValue("xl/worksheets/sheet1.xml")
        assertTrue("integer cell stays numeric", sheet.contains("<v>42</v>"))
        assertTrue("decimal cell stays numeric", sheet.contains("<v>12.5</v>"))
        assertTrue("text cell uses the string table", sheet.contains("t=\"s\""))
        val strings = parts.getValue("xl/sharedStrings.xml")
        assertTrue("escaped text", strings.contains("Ödeme &amp; Tahsilat &lt;x&gt; ğüşöçıİ"))
        val workbook = parts.getValue("xl/workbook.xml")
        assertTrue("sheet name loses brackets", !workbook.contains("[Şubat]"))
        assertTrue("sheet name keeps the title", workbook.contains("Satış"))
    }

    @Test fun `xlsx page break becomes a blank row and text blocks become rows`() {
        val spec =
            DocumentSpec(
                "xlsx",
                null,
                listOf(
                    DocBlock.Paragraph("merhaba"),
                    DocBlock.PageBreak,
                    DocBlock.Bullet("madde"),
                ),
            )
        val sheet = unzip(XlsxBuilder.build(spec)).getValue("xl/worksheets/sheet1.xml")
        assertTrue("blank separator row", sheet.contains("<row r=\"2\"></row>"))
        assertTrue("fallback sheet name", unzip(XlsxBuilder.build(spec)).getValue("xl/workbook.xml").contains("Sheet1"))
    }

    @Test fun `docx holds the office parts, heading, bullet, bold header and page break`() {
        val spec =
            DocumentSpec(
                "docx",
                "Rapor",
                listOf(
                    DocBlock.Heading("Başlık & <Gizli>"),
                    DocBlock.Bullet("Madde ğ"),
                    DocBlock.Table(
                        headers = listOf(DocCell.Text("Ad"), DocCell.Text("Puan")),
                        rows = listOf(listOf(DocCell.Text("Ayşe"), DocCell.Number(9.5))),
                    ),
                    DocBlock.PageBreak,
                ),
            )
        val parts = unzip(DocxBuilder.build(spec))
        val requiredParts =
            listOf("[Content_Types].xml", "_rels/.rels", "word/document.xml", "word/styles.xml", "word/numbering.xml")
        for (required in requiredParts) {
            assertTrue("missing part $required", required in parts)
        }
        val document = parts.getValue("word/document.xml")
        assertTrue("escaped heading", document.contains("Başlık &amp; &lt;Gizli&gt;"))
        assertTrue("heading style", document.contains("Heading1"))
        assertTrue("bullet numbering", document.contains("numId"))
        assertTrue("bold header cell", document.contains("<w:b/>"))
        assertTrue("numeric cell text", document.contains("9.5"))
        assertTrue("page break", document.contains("w:type=\"page\""))
        assertTrue("bullet numbering definition", parts.getValue("word/numbering.xml").contains("bullet"))
    }

    @Test fun `parser rejects empty blocks and unknown types`() {
        val empty =
            assertThrows(ToolArgumentException::class.java) {
                DocumentSpecParser.parse("pdf", null, JsonArray(emptyList()))
            }
        assertTrue(empty.message.orEmpty().contains("blocks must hold"))
        val unknown =
            assertThrows(ToolArgumentException::class.java) {
                DocumentSpecParser.parse("pdf", null, blocksOf("""{"blocks":[{"type":"chart","text":"x"}]}"""))
            }
        assertTrue(unknown.message.orEmpty().contains("type must be one of"))
    }

    @Test fun `parser rejects missing text, bad level and ragged rows`() {
        val missing =
            assertThrows(ToolArgumentException::class.java) {
                DocumentSpecParser.parse("pdf", null, blocksOf("""{"blocks":[{"type":"paragraph"}]}"""))
            }
        assertTrue(missing.message.orEmpty().contains("text is required"))
        val level =
            assertThrows(ToolArgumentException::class.java) {
                DocumentSpecParser.parse(
                    "pdf",
                    null,
                    blocksOf("""{"blocks":[{"type":"heading","text":"x","level":4}]}"""),
                )
            }
        assertTrue(level.message.orEmpty().contains("level must be 1, 2 or 3"))
        val ragged =
            assertThrows(ToolArgumentException::class.java) {
                DocumentSpecParser.parse(
                    "xlsx",
                    null,
                    blocksOf("""{"blocks":[{"type":"table","headers":["a","b"],"rows":[["yalnız"]]}]}"""),
                )
            }
        assertTrue(ragged.message.orEmpty().contains("must have 2 cells like the headers (was 1)"))
    }

    @Test fun `parser rejects bad cells, long titles and unknown block fields`() {
        val boolCell =
            assertThrows(ToolArgumentException::class.java) {
                DocumentSpecParser.parse(
                    "xlsx",
                    null,
                    blocksOf("""{"blocks":[{"type":"table","headers":["a"],"rows":[[true]]}]}"""),
                )
            }
        assertTrue(boolCell.message.orEmpty().contains("must be a finite number"))
        val title =
            assertThrows(ToolArgumentException::class.java) {
                DocumentSpecParser.parse(
                    "pdf",
                    "t".repeat(121),
                    blocksOf("""{"blocks":[{"type":"paragraph","text":"x"}]}"""),
                )
            }
        assertTrue(title.message.orEmpty().contains("title must be at most 120 characters"))
        val unknownField =
            assertThrows(ToolArgumentException::class.java) {
                DocumentSpecParser.parse(
                    "pdf",
                    null,
                    blocksOf("""{"blocks":[{"type":"heading","text":"x","color":"red"}]}"""),
                )
            }
        assertTrue(unknownField.message.orEmpty().contains("unknown field(s): color"))
    }

    @Test fun `parser keeps numbers numeric and trims text`() {
        val spec =
            DocumentSpecParser.parse(
                "xlsx",
                "  Başlık  ",
                blocksOf("""{"blocks":[{"type":"table","headers":["a"],"rows":[[2.5]]}]}"""),
            )
        val table = spec.blocks.single() as DocBlock.Table
        assertTrue("title trimmed", spec.title == "Başlık")
        assertTrue("number cell", table.rows.single().single() == DocCell.Number(2.5))
    }
}
