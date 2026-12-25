package dev.clavent.budget

import android.content.Context
import android.content.Intent
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import androidx.core.content.FileProvider
import java.io.File
import java.time.YearMonth

/**
 * Spec 2026-12-06: draws [BudgetReport] lines as an A4 PDF into cache/budget (shared only through the app's FileProvider,
 * like the doctor summary) and opens the share sheet. The file is replaced on every run.
 */
object BudgetPdf {
    private const val W = 595
    private const val H = 842
    private const val MARGIN = 48f

    fun write(
        context: Context,
        lines: List<ReportLine>,
        ym: YearMonth,
    ): File {
        val doc = PdfDocument()
        val title =
            Paint().apply {
                textSize = 18f
                typeface = Typeface.DEFAULT_BOLD
                isAntiAlias = true
            }
        val head =
            Paint().apply {
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                isAntiAlias = true
            }
        val body =
            Paint().apply {
                textSize = 10.5f
                isAntiAlias = true
            }
        val total =
            Paint().apply {
                textSize = 11f
                typeface = Typeface.DEFAULT_BOLD
                isAntiAlias = true
            }
        val small =
            Paint().apply {
                textSize = 9f
                color = 0xFF666666.toInt()
                isAntiAlias = true
            }
        var pageNo = 0
        var page: PdfDocument.Page? = null
        var y = 0f

        fun newPage() {
            page?.let(doc::finishPage)
            pageNo++
            page = doc.startPage(PdfDocument.PageInfo.Builder(W, H, pageNo).create())
            y = MARGIN
        }

        fun draw(
            l: ReportLine,
            paint: Paint,
            gapBefore: Float = 0f,
        ) {
            if (page == null || y + gapBefore + paint.textSize * 1.35f > H - MARGIN) newPage()
            y += gapBefore + paint.textSize * 1.35f
            val c = page!!.canvas
            val rightWidth = if (l.right.isEmpty()) 0f else paint.measureText(l.right) + 12f
            c.drawText(fit(l.left, paint, W - 2 * MARGIN - rightWidth), MARGIN, y, paint)
            if (l.right.isNotEmpty()) c.drawText(l.right, W - MARGIN - paint.measureText(l.right), y, paint)
        }

        lines.forEach { l ->
            when (l.style) {
                ReportLine.Style.TITLE -> draw(l, title)
                ReportLine.Style.MADE -> draw(l, small)
                ReportLine.Style.HEAD -> draw(l, head, gapBefore = 10f)
                ReportLine.Style.ROW -> draw(l, body)
                ReportLine.Style.TOTAL -> draw(l, total)
                ReportLine.Style.NOTE -> draw(l, small, gapBefore = 12f)
            }
        }
        page?.let(doc::finishPage)
        val dir = File(context.cacheDir, "budget").apply { mkdirs() }
        dir.listFiles()?.forEach { it.delete() }
        val file = File(dir, "butce-$ym.pdf")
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
        context.startActivity(Intent.createChooser(send, context.getString(R.string.budget_pdf_share)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** Cuts [text] with "…" so it ends before the right column. */
    private fun fit(
        text: String,
        paint: Paint,
        width: Float,
    ): String {
        if (paint.measureText(text) <= width) return text
        var end = text.length
        while (end > 1 && paint.measureText(text.substring(0, end) + "…") > width) end--
        return text.substring(0, end) + "…"
    }
}
