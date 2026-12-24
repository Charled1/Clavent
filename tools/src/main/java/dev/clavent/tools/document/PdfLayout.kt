package dev.clavent.tools.document

/** One drawing operation of a laid-out PDF page; the Android renderer executes these verbatim. */
sealed interface PdfOp {
    data class DrawText(
        val text: String,
        val x: Float,
        val y: Float,
        val fontSize: Float,
        val bold: Boolean,
    ) : PdfOp

    data class DrawRect(
        val left: Float,
        val top: Float,
        val right: Float,
        val bottom: Float,
    ) : PdfOp
}

/** One A4 page of drawing operations, top-left origin, points. */
data class PdfPage(val ops: List<PdfOp>)

/**
 * Pure PDF layout: turns a [DocumentSpec] into A4 pages of text/rect operations. Text wrapping uses a
 * per-style average character width, so pagination is deterministic and unit-testable without Android.
 * Turkish characters render with the system sans typeface in the renderer.
 */
object PdfLayout {
    const val PAGE_W = 595f
    const val PAGE_H = 842f
    const val MARGIN = 48f
    const val CONTENT_W = PAGE_W - 2 * MARGIN

    private const val TITLE_SIZE = 20f
    private const val HEADING1_SIZE = 16f
    private const val HEADING2_SIZE = 14f
    private const val HEADING3_SIZE = 12f
    private const val BODY_SIZE = 11f
    private const val CELL_SIZE = 10f
    private const val LINE_HEIGHT_FACTOR = 1.4f
    private const val CELL_LINE_H = CELL_SIZE * LINE_HEIGHT_FACTOR
    private const val CELL_PAD = 4f
    private const val BULLET_INDENT = 14f
    private const val TITLE_GAP_AFTER = 14f
    private const val PARAGRAPH_GAP_AFTER = 6f
    private const val BULLET_GAP_AFTER = 4f
    private const val TABLE_GAP_AFTER = 6f
    private const val HEADING1_GAP_BEFORE = 12f
    private const val HEADING2_GAP_BEFORE = 8f
    private const val HEADING1_GAP_AFTER = 6f
    private const val HEADING2_GAP_AFTER = 4f
    private const val CHAR_WIDTH_BOLD = 0.56f
    private const val CHAR_WIDTH_REGULAR = 0.52f

    fun plan(spec: DocumentSpec): List<PdfPage> {
        val layout = Layout()
        spec.title?.let { title ->
            layout.addWrapped(title.replace('\t', ' '), TITLE_SIZE, bold = true)
            layout.y += TITLE_GAP_AFTER
        }
        for (block in spec.blocks) {
            when (block) {
                is DocBlock.Heading -> {
                    val size = headingSize(block.level)
                    if (!layout.atTop) layout.y += headingGapBefore(block.level)
                    layout.addWrapped(block.text, size, bold = true)
                    layout.y += headingGapAfter(block.level)
                }
                is DocBlock.Paragraph -> {
                    layout.addWrapped(block.text, BODY_SIZE, bold = false)
                    layout.y += PARAGRAPH_GAP_AFTER
                }
                is DocBlock.Bullet -> layout.addBullet(block.text)
                is DocBlock.Table -> layout.addTable(block)
                DocBlock.PageBreak -> layout.newPage()
            }
        }
        return layout.finish()
    }

    private fun headingSize(level: Int): Float =
        when (level.coerceIn(DocumentLimits.MIN_HEADING_LEVEL, DocumentLimits.MAX_HEADING_LEVEL)) {
            1 -> HEADING1_SIZE
            2 -> HEADING2_SIZE
            else -> HEADING3_SIZE
        }

    private fun headingGapBefore(level: Int): Float =
        if (level == DocumentLimits.MIN_HEADING_LEVEL) HEADING1_GAP_BEFORE else HEADING2_GAP_BEFORE

    private fun headingGapAfter(level: Int): Float =
        if (level == DocumentLimits.MIN_HEADING_LEVEL) HEADING1_GAP_AFTER else HEADING2_GAP_AFTER

    /** Wraps [text] into lines of at most the estimated character budget, hard-splitting long words. */
    internal fun wrap(
        text: String,
        maxWidth: Float,
        fontSize: Float,
        bold: Boolean,
    ): List<String> {
        val factor = if (bold) CHAR_WIDTH_BOLD else CHAR_WIDTH_REGULAR
        val maxChars = (maxWidth / (fontSize * factor)).toInt().coerceAtLeast(1)
        val out = mutableListOf<String>()
        for (segment in text.replace('\t', ' ').split('\n')) wrapSegment(segment, maxChars, out)
        return out.ifEmpty { listOf("") }
    }

    private fun wrapSegment(
        segment: String,
        maxChars: Int,
        out: MutableList<String>,
    ) {
        val words = segment.split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) {
            out += ""
            return
        }
        var line = ""
        for (word in words) {
            for (piece in hardSplit(word, maxChars)) line = appendPiece(out, line, piece, maxChars)
        }
        out += line
    }

    private fun appendPiece(
        out: MutableList<String>,
        line: String,
        piece: String,
        maxChars: Int,
    ): String =
        when {
            line.isEmpty() -> piece
            line.length + 1 + piece.length <= maxChars -> "$line $piece"
            else -> {
                out += line
                piece
            }
        }

    private fun hardSplit(
        word: String,
        maxChars: Int,
    ): List<String> {
        if (word.length <= maxChars) return listOf(word)
        val pieces = mutableListOf<String>()
        var start = 0
        while (start < word.length) {
            pieces += word.substring(start, minOf(start + maxChars, word.length))
            start += maxChars
        }
        return pieces
    }

    private class Layout {
        private val pages = mutableListOf<PdfPage>()
        private var ops = mutableListOf<PdfOp>()

        var y = MARGIN

        val atTop: Boolean get() = y <= MARGIN

        fun finish(): List<PdfPage> {
            if (ops.isNotEmpty() || pages.isEmpty()) pages += PdfPage(ops)
            return pages
        }

        fun newPage() {
            pages += PdfPage(ops)
            ops = mutableListOf()
            y = MARGIN
        }

        private fun ensure(height: Float) {
            if (y + height > PAGE_H - MARGIN) newPage()
        }

        fun addWrapped(
            text: String,
            fontSize: Float,
            bold: Boolean,
            x: Float = MARGIN,
            width: Float = CONTENT_W,
        ) {
            val lineHeight = fontSize * LINE_HEIGHT_FACTOR
            for (line in wrap(text, width, fontSize, bold)) {
                ensure(lineHeight)
                ops += PdfOp.DrawText(line, x, y + fontSize, fontSize, bold)
                y += lineHeight
            }
        }

        fun addBullet(text: String) {
            val lineHeight = BODY_SIZE * LINE_HEIGHT_FACTOR
            val lines = wrap(text, CONTENT_W - BULLET_INDENT, BODY_SIZE, bold = false)
            lines.forEachIndexed { index, line ->
                ensure(lineHeight)
                val prefix = if (index == 0) "\u2022 " else ""
                val x = if (index == 0) MARGIN else MARGIN + BULLET_INDENT
                ops += PdfOp.DrawText(prefix + line, x, y + BODY_SIZE, BODY_SIZE, bold = false)
                y += lineHeight
            }
            y += BULLET_GAP_AFTER
        }

        fun addTable(table: DocBlock.Table) {
            val colW = CONTENT_W / table.headers.size
            val header = prepare(table.headers, colW, bold = true)
            if (y + header.height > PAGE_H - MARGIN && ops.isNotEmpty()) newPage()
            drawPrepared(header, colW, bold = true)
            for (row in table.rows) {
                val prepared = prepare(row, colW, bold = false)
                when {
                    y + prepared.height <= PAGE_H - MARGIN -> drawPrepared(prepared, colW, bold = false)
                    prepared.height <= PAGE_H - 2 * MARGIN -> {
                        newPage()
                        drawPrepared(header, colW, bold = true)
                        drawPrepared(prepared, colW, bold = false)
                    }
                    else -> drawFlow(prepared, header, colW)
                }
            }
            y += TABLE_GAP_AFTER
        }

        private data class PreparedRow(
            val cells: List<List<String>>,
            val height: Float,
        )

        private fun prepare(
            cells: List<DocCell>,
            colW: Float,
            bold: Boolean,
        ): PreparedRow {
            val wrapped = cells.map { wrap(docCellText(it), colW - 2 * CELL_PAD, CELL_SIZE, bold) }
            val lines = wrapped.maxOfOrNull { it.size } ?: 1
            return PreparedRow(wrapped, lines * CELL_LINE_H + 2 * CELL_PAD)
        }

        private fun drawPrepared(
            row: PreparedRow,
            colW: Float,
            bold: Boolean,
        ) {
            val top = y
            row.cells.forEachIndexed { col, cellLines ->
                val left = MARGIN + col * colW
                ops += PdfOp.DrawRect(left, top, left + colW, top + row.height)
                cellLines.forEachIndexed { lineIndex, line ->
                    ops +=
                        PdfOp.DrawText(
                            line,
                            left + CELL_PAD,
                            top + CELL_PAD + CELL_SIZE + lineIndex * CELL_LINE_H,
                            CELL_SIZE,
                            bold,
                        )
                }
            }
            y += row.height
        }

        /** A row taller than one page: lines flow across pages, the header repeats, boxes segment. */
        private fun drawFlow(
            row: PreparedRow,
            header: PreparedRow,
            colW: Float,
        ) {
            val maxLines = row.cells.maxOfOrNull { it.size } ?: 1
            for (lineIndex in 0 until maxLines) {
                if (y + CELL_LINE_H + 2 * CELL_PAD > PAGE_H - MARGIN) {
                    newPage()
                    drawPrepared(header, colW, bold = true)
                }
                val top = y
                row.cells.forEachIndexed { col, cellLines ->
                    val left = MARGIN + col * colW
                    ops += PdfOp.DrawRect(left, top, left + colW, top + CELL_LINE_H + 2 * CELL_PAD)
                    cellLines.getOrNull(lineIndex)?.let { line ->
                        ops += PdfOp.DrawText(line, left + CELL_PAD, top + CELL_PAD + CELL_SIZE, CELL_SIZE, false)
                    }
                }
                y += CELL_LINE_H + 2 * CELL_PAD
            }
        }
    }
}

/** Cell text as printed: numbers use the Excel-style form, text stays verbatim. */
internal fun docCellText(cell: DocCell): String =
    when (cell) {
        is DocCell.Text -> cell.value
        is DocCell.Number -> formatDocNumber(cell.value)
    }
