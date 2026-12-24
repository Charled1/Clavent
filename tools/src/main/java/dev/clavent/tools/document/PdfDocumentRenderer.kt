package dev.clavent.tools.document

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import java.io.File

/**
 * Thin Android renderer: executes the pure [PdfLayout] plan on an A4 [PdfDocument]. The default
 * typefaces carry the Turkish glyphs; layout and pagination stay in [PdfLayout] (unit tested).
 */
object PdfDocumentRenderer {
    fun render(
        spec: DocumentSpec,
        out: File,
    ) {
        val pages = PdfLayout.plan(spec)
        val document = PdfDocument()
        try {
            pages.forEachIndexed { index, page ->
                val info =
                    PdfDocument.PageInfo.Builder(
                        PdfLayout.PAGE_W.toInt(),
                        PdfLayout.PAGE_H.toInt(),
                        index + 1,
                    ).create()
                val pdfPage = document.startPage(info)
                draw(page, pdfPage.canvas)
                document.finishPage(pdfPage)
            }
            out.parentFile?.mkdirs()
            out.outputStream().use { document.writeTo(it) }
        } finally {
            document.close()
        }
    }

    private fun draw(
        page: PdfPage,
        canvas: Canvas,
    ) {
        for (op in page.ops) {
            when (op) {
                is PdfOp.DrawText -> canvas.drawText(op.text, op.x, op.y, textPaint(op.fontSize, op.bold))
                is PdfOp.DrawRect -> canvas.drawRect(op.left, op.top, op.right, op.bottom, RECT_PAINT)
            }
        }
    }

    private fun textPaint(
        fontSize: Float,
        bold: Boolean,
    ): Paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = fontSize
            typeface = if (bold) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
            color = Color.BLACK
        }

    private val RECT_PAINT =
        Paint().apply {
            style = Paint.Style.STROKE
            strokeWidth = RECT_STROKE_WIDTH
            color = Color.BLACK
        }

    private const val RECT_STROKE_WIDTH = 0.75f
}
