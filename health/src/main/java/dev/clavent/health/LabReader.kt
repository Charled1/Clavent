package dev.clavent.health

import dev.clavent.tools.media.PdfPages
import dev.clavent.tools.screen.ocrImageFile
import dev.clavent.tools.screen.recognize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** Reads a lab sheet (picture or PDF, chat upload or shared storage) into OCR text with table rows joined. */
class LabReader(
    private val upload: (String) -> File?,
    private val shared: (String) -> File?,
) {
    suspend fun read(path: String): Result<String> =
        withContext(Dispatchers.IO) {
            val f =
                LabInput.locate(path, upload, shared)
                    ?: return@withContext fail("REFUSED: give a chat upload or a shared storage path such as /sdcard/Download/tahlil.pdf.")
            if (!f.isFile) return@withContext fail("NOT_FOUND: $path")
            val kind = LabInput.kind(f) ?: return@withContext fail("Not a picture or a PDF.")
            runCatching {
                when (kind) {
                    LabInput.Kind.IMAGE -> LabParse.joinRows(ocrImageFile(f))
                    LabInput.Kind.PDF ->
                        PdfPages.open(f) { pdf ->
                            buildString {
                                for (i in 0 until minOf(pdf.pageCount, LabInput.MAX_PDF_PAGES)) {
                                    if (isNotEmpty()) append('\n')
                                    append(LabParse.joinRows(recognize(PdfPages.page(pdf, i))))
                                }
                            }
                        }
                }
            }.recoverCatching { throw IllegalStateException("Could not read that file (${it.javaClass.simpleName}).") }
        }

    private fun fail(msg: String) = Result.failure<String>(IllegalArgumentException(msg))
}
