package dev.clavent.tools.document

private const val DOCX_XML_DECL = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>\n"
private const val W_NS = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"

/**
 * Minimal valid DOCX (Office Open XML) written with java.util.zip: Title/Heading styles, one bullet
 * numbering definition, bordered tables and A4 section margins. Headings keep their level style.
 */
object DocxBuilder {
    /** A4 width minus 2 x 1134 twips margins. */
    private const val TEXT_WIDTH_TWIPS = 9638

    private const val MIN_COLUMN_WIDTH_TWIPS = 200

    fun build(spec: DocumentSpec): ByteArray =
        zipParts(
            listOf(
                "[Content_Types].xml" to contentTypesXml(),
                "_rels/.rels" to rootRelsXml(),
                "word/document.xml" to documentXml(spec),
                "word/_rels/document.xml.rels" to documentRelsXml(),
                "word/styles.xml" to stylesXml(),
                "word/numbering.xml" to numberingXml(),
            ),
        )

    private fun documentXml(spec: DocumentSpec): String {
        val body = StringBuilder()
        spec.title?.let { body.append(paragraph(it, "Title")) }
        for (block in spec.blocks) {
            when (block) {
                is DocBlock.Heading -> {
                    val level =
                        block.level.coerceIn(
                            DocumentLimits.MIN_HEADING_LEVEL,
                            DocumentLimits.MAX_HEADING_LEVEL,
                        )
                    body.append(paragraph(block.text, "Heading$level"))
                }
                is DocBlock.Paragraph -> body.append(paragraph(block.text, null))
                is DocBlock.Bullet -> body.append(bullet(block.text))
                is DocBlock.Table -> body.append(table(block))
                DocBlock.PageBreak -> body.append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
            }
        }
        val section =
            "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>" +
                "<w:pgMar w:top=\"1134\" w:right=\"1134\" w:bottom=\"1134\" w:left=\"1134\"/></w:sectPr>"
        return DOCX_XML_DECL +
            "<w:document xmlns:w=\"$W_NS\"><w:body>$body$section</w:body></w:document>"
    }

    private fun contentTypesXml(): String =
        DOCX_XML_DECL +
            "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">" +
            "<Default Extension=\"rels\" " +
            "ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>" +
            "<Default Extension=\"xml\" ContentType=\"application/xml\"/>" +
            "<Override PartName=\"/word/document.xml\" " +
            "ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>" +
            "<Override PartName=\"/word/styles.xml\" " +
            "ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>" +
            "<Override PartName=\"/word/numbering.xml\" " +
            "ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.numbering+xml\"/>" +
            "</Types>"

    private fun rootRelsXml(): String =
        DOCX_XML_DECL +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" " +
            "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" " +
            "Target=\"word/document.xml\"/></Relationships>"

    private fun documentRelsXml(): String =
        DOCX_XML_DECL +
            "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">" +
            "<Relationship Id=\"rId1\" " +
            "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" " +
            "Target=\"styles.xml\"/>" +
            "<Relationship Id=\"rId2\" " +
            "Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/numbering\" " +
            "Target=\"numbering.xml\"/></Relationships>"

    private fun paragraph(
        text: String,
        style: String?,
        bold: Boolean = false,
    ): String {
        val pPr = style?.let { "<w:pPr><w:pStyle w:val=\"$it\"/></w:pPr>" }.orEmpty()
        return "<w:p>$pPr${run(text, bold)}</w:p>"
    }

    private fun bullet(text: String): String =
        "<w:p><w:pPr><w:pStyle w:val=\"ListParagraph\"/>" +
            "<w:numPr><w:ilvl w:val=\"0\"/><w:numId w:val=\"1\"/></w:numPr></w:pPr>" +
            run(text, bold = false) +
            "</w:p>"

    private fun run(
        text: String,
        bold: Boolean,
    ): String {
        val props = if (bold) "<w:rPr><w:b/></w:rPr>" else ""
        return "<w:r>$props<w:t xml:space=\"preserve\">${xmlEscape(text)}</w:t></w:r>"
    }

    private fun table(block: DocBlock.Table): String {
        val borders =
            "<w:tblBorders>" +
                "<w:top w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>" +
                "<w:left w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>" +
                "<w:bottom w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>" +
                "<w:right w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>" +
                "<w:insideH w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>" +
                "<w:insideV w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"auto\"/>" +
                "</w:tblBorders>"
        val colWidth = (TEXT_WIDTH_TWIPS / block.headers.size).coerceAtLeast(MIN_COLUMN_WIDTH_TWIPS)
        val grid = block.headers.joinToString("") { "<w:gridCol w:w=\"$colWidth\"/>" }

        fun row(
            cells: List<DocCell>,
            bold: Boolean,
        ): String =
            cells.joinToString("", prefix = "<w:tr>", postfix = "</w:tr>") { cell ->
                "<w:tc><w:tcPr><w:tcW w:w=\"$colWidth\" w:type=\"dxa\"/></w:tcPr>" +
                    "<w:p>${run(docCellText(cell), bold)}</w:p></w:tc>"
            }
        return "<w:tbl><w:tblPr><w:tblW w:w=\"0\" w:type=\"auto\"/>$borders</w:tblPr>" +
            "<w:tblGrid>$grid</w:tblGrid>" +
            row(block.headers, bold = true) +
            block.rows.joinToString("") { row(it, bold = false) } +
            "</w:tbl>"
    }
}

private fun stylesXml(): String {
    fun style(
        id: String,
        name: String,
        default: Boolean,
        size: Int?,
        bold: Boolean,
    ): String {
        val defaultXml = if (default) " w:default=\"1\"" else ""
        val props =
            buildString {
                if (bold) append("<w:b/>")
                if (size != null) append("<w:sz w:val=\"$size\"/>")
            }
        val rPr = if (props.isEmpty()) "" else "<w:rPr>$props</w:rPr>"
        return "<w:style w:type=\"paragraph\"$defaultXml w:styleId=\"$id\">" +
            "<w:name w:val=\"$name\"/>$rPr</w:style>"
    }

    return DOCX_XML_DECL +
        "<w:styles xmlns:w=\"$W_NS\">" +
        "<w:docDefaults><w:rPrDefault><w:rPr>" +
        "<w:rFonts w:ascii=\"Calibri\" w:hAnsi=\"Calibri\"/><w:sz w:val=\"22\"/>" +
        "</w:rPr></w:rPrDefault></w:docDefaults>" +
        style("Normal", "Normal", default = true, size = null, bold = false) +
        style("Title", "Title", default = false, size = 56, bold = true) +
        style("Heading1", "heading 1", default = false, size = 44, bold = true) +
        style("Heading2", "heading 2", default = false, size = 36, bold = true) +
        style("Heading3", "heading 3", default = false, size = 32, bold = true) +
        style("ListParagraph", "List Paragraph", default = false, size = null, bold = false) +
        "</w:styles>"
}

private fun numberingXml(): String =
    DOCX_XML_DECL +
        "<w:numbering xmlns:w=\"$W_NS\">" +
        "<w:abstractNum w:abstractNumId=\"1\">" +
        "<w:lvl w:ilvl=\"0\"><w:start w:val=\"1\"/><w:numFmt w:val=\"bullet\"/>" +
        "<w:lvlText w:val=\"\u2022\"/><w:lvlJc w:val=\"left\"/>" +
        "<w:pPr><w:ind w:left=\"720\" w:hanging=\"360\"/></w:pPr>" +
        "<w:rPr><w:rFonts w:ascii=\"Symbol\" w:hAnsi=\"Symbol\"/></w:rPr></w:lvl>" +
        "</w:abstractNum>" +
        "<w:num w:numId=\"1\"><w:abstractNumId w:val=\"1\"/></w:num>" +
        "</w:numbering>"
