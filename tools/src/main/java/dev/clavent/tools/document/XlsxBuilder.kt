package dev.clavent.tools.document

private const val XML_DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
private const val ALPHABET_SIZE = 26
private const val MAX_SHEET_NAME_LENGTH = 31

/**
 * Minimal valid XLSX (Office Open XML) written with java.util.zip: one worksheet, shared strings.
 * Heading/paragraph/bullet blocks become single-cell rows, tables become header + data rows and a
 * page break becomes a blank row. Numbers stay numeric cells; text goes through the string table.
 */
object XlsxBuilder {
    fun build(spec: DocumentSpec): ByteArray {
        val strings = LinkedHashMap<String, Int>()

        fun stringIndex(text: String): Int = strings.getOrPut(text) { strings.size }

        val sheetRows =
            rowsOf(spec).mapIndexed { rowIndex, row -> rowXml(rowIndex + 1, row, ::stringIndex) }
        return zipParts(
            listOf(
                "[Content_Types].xml" to contentTypesXml(),
                "_rels/.rels" to rootRelsXml(),
                "xl/workbook.xml" to workbookXml(sheetName(spec.title)),
                "xl/_rels/workbook.xml.rels" to workbookRelsXml(),
                "xl/worksheets/sheet1.xml" to sheetXml(sheetRows),
                "xl/sharedStrings.xml" to sharedStringsXml(strings),
            ),
        )
    }

    private fun rowsOf(spec: DocumentSpec): List<List<DocCell>> {
        val rows = mutableListOf<List<DocCell>>()
        for (block in spec.blocks) {
            when (block) {
                is DocBlock.Heading -> rows.add(listOf(DocCell.Text(block.text)))
                is DocBlock.Paragraph -> rows.add(listOf(DocCell.Text(block.text)))
                is DocBlock.Bullet -> rows.add(listOf(DocCell.Text(block.text)))
                is DocBlock.Table -> {
                    rows.add(block.headers)
                    rows.addAll(block.rows)
                }
                DocBlock.PageBreak -> rows.add(emptyList())
            }
        }
        return rows
    }

    private fun rowXml(
        rowNumber: Int,
        row: List<DocCell>,
        stringIndex: (String) -> Int,
    ): String {
        val cells =
            row.mapIndexed { colIndex, cell ->
                val ref = "${columnLetters(colIndex)}$rowNumber"
                when (cell) {
                    is DocCell.Text -> "<c r=\"$ref\" t=\"s\"><v>${stringIndex(cell.value)}</v></c>"
                    is DocCell.Number -> "<c r=\"$ref\"><v>${formatDocNumber(cell.value)}</v></c>"
                }
            }
        return "<row r=\"$rowNumber\">${cells.joinToString("")}</row>"
    }

    private fun columnLetters(index: Int): String {
        var remaining = index + 1
        val letters = StringBuilder()
        while (remaining > 0) {
            letters.append(('A'.code + (remaining - 1) % ALPHABET_SIZE).toChar())
            remaining = (remaining - 1) / ALPHABET_SIZE
        }
        return letters.reverse().toString()
    }

    private fun contentTypesXml(): String =
        XML_DECL +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" " +
            "ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/xl/workbook.xml\" " +
            "ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml\"/>" +
            "<Override PartName=\"/xl/worksheets/sheet1.xml\" " +
            "ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml\"/>" +
            "<Override PartName=\"/xl/sharedStrings.xml\" " +
            "ContentType=\"application/vnd.openxmlformats-officedocument.spreadsheetml.sharedStrings+xml\"/>" +
            "</Types>"

    private fun rootRelsXml(): String =
        XML_DECL +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" " +
            "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" " +
            "Target=\"xl/workbook.xml\"/></Relationships>"

    private fun workbookXml(name: String): String =
        XML_DECL +
            "<workbook xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" " +
            "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\">" +
            "<sheets><sheet name=\"${xmlEscape(name)}\" sheetId=\"1\" r:id=\"rId1\"/></sheets></workbook>"

    private fun workbookRelsXml(): String =
        XML_DECL +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" " +
            "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/worksheet\" " +
            "Target=\"worksheets/sheet1.xml\"/>" +
            "<Relationship Id=\"rId2\" " +
            "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/sharedStrings\" " +
            "Target=\"sharedStrings.xml\"/></Relationships>"

    private fun sheetXml(rows: List<String>): String =
        XML_DECL +
            "<worksheet xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\">" +
            "<sheetData>${rows.joinToString("")}</sheetData></worksheet>"

    private fun sharedStringsXml(strings: Map<String, Int>): String {
        val items =
            strings.keys.joinToString("") { key ->
                "<si><t xml:space=\"preserve\">${xmlEscape(key)}</t></si>"
            }
        return XML_DECL +
            "<sst xmlns=\"http://schemas.openxmlformats.org/spreadsheetml/2006/main\" " +
            "count=\"${strings.size}\" uniqueCount=\"${strings.size}\">$items</sst>"
    }
}

/** Worksheet name from the title: Excel forbids []:*?/\ and caps names at 31 characters. */
internal fun sheetName(title: String?): String {
    val cleaned =
        title.orEmpty()
            .map { c -> if (c in "[]:*?/\\" || c.isISOControl()) ' ' else c }
            .joinToString("")
            .trim()
    return cleaned.take(MAX_SHEET_NAME_LENGTH).ifBlank { "Sheet1" }
}
