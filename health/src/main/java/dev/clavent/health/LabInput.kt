package dev.clavent.health

import java.io.File

/** Where a lab sheet may come from and what it may be (Orion t2): a chat upload or shared storage; a picture or a PDF. */
object LabInput {
    enum class Kind { IMAGE, PDF }

    private val IMAGES = setOf("jpg", "jpeg", "png", "webp", "heic", "bmp")

    /** PDF pages read for one draft: a lab report is a few pages; more would be a different document. */
    const val MAX_PDF_PAGES = 5

    fun kind(f: File): Kind? =
        when (f.extension.lowercase()) {
            in IMAGES -> Kind.IMAGE
            "pdf" -> Kind.PDF
            else -> null
        }

    /** A chat upload first, then a file in shared storage; null when the path is neither (refused). */
    fun locate(
        path: String,
        upload: (String) -> File?,
        shared: (String) -> File?,
    ): File? = upload(path) ?: shared(path)
}
