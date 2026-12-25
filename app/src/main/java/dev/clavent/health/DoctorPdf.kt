package dev.clavent.health

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import dev.clavent.R
import java.io.File

/**
 * ADR-0045 slice 4: writes a [DoctorSheet] as an A4 PDF into cache/health (the only health folder the FileProvider
 * shares) and opens the share sheet. The file is replaced on every run, so only the latest page sits on the phone.
 */
internal object DoctorPdf {
    private const val W = 595
    private const val H = 842
    private const val MARGIN = 48f
    private const val GREY = 0xFF666666.toInt()

    /** Where the table's second and third column begin. */
    private val COLUMNS = listOf(MARGIN, 300f, 430f)

    private fun paint(
        size: Float,
        bold: Boolean = false,
        ink: Int = 0xFF000000.toInt(),
    ) = Paint().apply {
        textSize = size
        typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        color = ink
        isAntiAlias = true
    }

    private val title = paint(18f, bold = true)
    private val head = paint(13f, bold = true)
    private val body = paint(10.5f)
    private val strong = paint(10.5f, bold = true)
    private val faint = paint(10.5f, ink = GREY)
    private val small = paint(9f, ink = GREY)

    fun write(
        context: Context,
        sheet: DoctorSheet,
    ): File {
        val doc = PdfDocument()
        val pen = Pen(doc)
        pen.text(sheet.title, title)
        pen.text(sheet.range, body)
        if (sheet.sections.isEmpty()) pen.text(context.getString(R.string.health_pdf_none), body, 8f)
        sheet.sections.forEach { s ->
            pen.text(s.title, head, 10f)
            s.intro?.let { pen.text(it, faint) }
            s.table.forEach { r ->
                pen.row(
                    r.cells,
                    if (r.strong) {
                        strong
                    } else if (r.faint) {
                        faint
                    } else {
                        body
                    },
                )
            }
            s.lines.forEach { pen.text(it, body, 2f) }
        }
        pen.text(sheet.footer, small, 12f)
        pen.close()
        val dir = File(context.cacheDir, "health").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "health-summary-${sheet.date}.pdf")
        file.outputStream().use(doc::writeTo)
        doc.close()
        return file
    }

    fun share(
        context: Context,
        file: File,
    ) {
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        val send =
            Intent(Intent.ACTION_SEND)
                .setType("application/pdf")
                .putExtra(Intent.EXTRA_STREAM, uri)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        context.startActivity(Intent.createChooser(send, context.getString(R.string.health_pdf_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Writes from the top down and turns the page when it is full. */
    private class Pen(private val doc: PdfDocument) {
        private var number = 0
        private var page: PdfDocument.Page = next()
        private var y = MARGIN

        private fun next() = doc.startPage(PdfDocument.PageInfo.Builder(W, H, ++number).create())

        private fun down(by: Float) {
            if (y + by > H - MARGIN) {
                doc.finishPage(page)
                page = next()
                y = MARGIN
            }
            y += by
        }

        fun text(
            text: String,
            paint: Paint,
            gap: Float = 0f,
        ) = wrap(text, paint, W - 2 * MARGIN).forEachIndexed { i, line ->
            down(paint.textSize * LINE + if (i == 0) gap else 0f)
            page.canvas.drawText(line, MARGIN, y, paint)
        }

        fun row(
            cells: List<String>,
            paint: Paint,
        ) {
            down(paint.textSize * ROW)
            cells.zip(COLUMNS).forEach { (cell, x) -> page.canvas.drawText(cell, x, y, paint) }
        }

        fun close() = doc.finishPage(page)
    }

    private const val LINE = 1.35f
    private const val ROW = 1.6f

    /** Greedy word wrap to [width] points. */
    private fun wrap(
        text: String,
        paint: Paint,
        width: Float,
    ): List<String> {
        val out = mutableListOf<String>()
        var line = ""
        for (word in text.split(' ')) {
            val next = if (line.isEmpty()) word else "$line $word"
            if (paint.measureText(next) <= width || line.isEmpty()) {
                line = next
            } else {
                out += line
                line = word
            }
        }
        if (line.isNotEmpty()) out += line
        return out
    }
}
