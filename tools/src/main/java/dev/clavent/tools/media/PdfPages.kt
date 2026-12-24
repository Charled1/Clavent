package dev.clavent.tools.media

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import java.io.File

/** PDF pages as bitmaps for OCR (system PdfRenderer): document_text and the lab draft read PDFs the same way. */
object PdfPages {
    inline fun <T> open(
        f: File,
        block: (PdfRenderer) -> T,
    ): T = ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> PdfRenderer(fd).use(block) }

    /** Same renderer over an already-open descriptor (a SAF document uri has no file path, ADR-0073). */
    inline fun <T> openDescriptor(
        fd: ParcelFileDescriptor,
        block: (PdfRenderer) -> T,
    ): T = PdfRenderer(fd).use(block)

    /** Page [i] on white, its longest side [side] px (enough for text, bounded memory). */
    fun page(
        pdf: PdfRenderer,
        i: Int,
        side: Int = 1600,
    ): Bitmap =
        pdf.openPage(i).use { page ->
            val scale = side.toFloat() / maxOf(page.width, page.height)
            Bitmap.createBitmap((page.width * scale).toInt(), (page.height * scale).toInt(), Bitmap.Config.ARGB_8888).also {
                it.eraseColor(Color.WHITE)
                page.render(it, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
            }
        }
}
