package dev.clavent.archivefiles

import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import dev.clavent.ClaventApp
import dev.clavent.memory.ArchiveCandidate
import dev.clavent.memory.ArchiveFileEntry
import dev.clavent.memory.ArchiveIndexUpdater
import dev.clavent.memory.ArchiveSourceKind
import dev.clavent.memory.JsonArchiveFileStore
import dev.clavent.tools.media.PdfPages
import dev.clavent.tools.screen.ocrImageFile
import dev.clavent.tools.screen.recognize
import kotlinx.coroutines.runBlocking
import java.io.File

private const val SECONDS_MS = 1_000L
private const val PDF_INDEX_PAGES = 3
private const val COL_ID = 0
private const val COL_DATA = 1
private const val COL_BUCKET = 2
private const val COL_TAKEN = 3
private const val COL_ADDED = 4
private const val COL_SIZE = 5
private const val COL_MODIFIED = 6
private const val COL_PDF_ID = 0
private const val COL_PDF_NAME = 1
private const val COL_PDF_MIME = 2
private const val COL_PDF_LAST_MODIFIED = 3
private const val COL_PDF_SIZE = 4

/** The on-device archive index (ADR-0073): one JSON file under filesDir, never anywhere else. */
fun archiveFileStore(context: Context): JsonArchiveFileStore =
    JsonArchiveFileStore(File(File(context.filesDir, "archive-files"), "index.json"))

/** Every indexed entry, newest first as stored; an unreadable index reads as empty and rebuilds next pass. */
fun archiveFileEntries(context: Context): List<ArchiveFileEntry> =
    runCatching { archiveFileStore(context).load() }.getOrDefault(emptyList())

/**
 * One indexing pass over the sources the user picked (ADR-0073): the Camera/Screenshots gallery buckets
 * and/or their SAF PDF folder. While the opt-in is off or no source is picked this returns 0 without
 * touching storage permission, the gallery or any file. Blocking (OCR/PDF work); call off the main
 * thread. Extracted text is never logged �?" only the indexed count returns.
 */
fun indexArchiveFilesNow(app: ClaventApp): Int {
    val settings = app.settings
    if (!settings.archiveFilesEnabled.value) return 0
    // With the opt-in on but no source picked the candidate set is empty, so the pass only prunes:
    // unpicking the last source removes its entries instead of leaving them searchable.
    val candidates =
        if (settings.archiveFilesSourcesSelected()) {
            galleryCandidates(
                app,
                camera = settings.archiveFilesCamera.value,
                screenshots = settings.archiveFilesScreenshots.value,
            ) + pdfCandidates(app, settings.archiveFilesPdfFolder.value)
        } else {
            emptyList()
        }
    // No local embedding model ships today, and a remote one would send the extracted text off the
    // device, which this index promises not to do; the entry field stays ready for a local embedder.
    return ArchiveIndexUpdater(archiveFileStore(app)).update(
        enabled = true,
        sourcesSelected = true,
        candidates = candidates,
        extract = { candidate -> extractArchiveText(app, candidate) },
    )
}

/** Gallery candidates from the picked buckets; nothing is queried without the storage permission. */
private fun galleryCandidates(
    context: Context,
    camera: Boolean,
    screenshots: Boolean,
): List<ArchiveCandidate> {
    val bucketsPicked = camera || screenshots
    val granted =
        bucketsPicked &&
            context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
    if (!granted) return emptyList()
    val cols =
        arrayOf(
            MediaStore.MediaColumns._ID,
            MediaStore.MediaColumns.DATA,
            MediaStore.MediaColumns.BUCKET_DISPLAY_NAME,
            MediaStore.MediaColumns.DATE_TAKEN,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.SIZE,
            MediaStore.MediaColumns.DATE_MODIFIED,
        )
    val out = ArrayList<ArchiveCandidate>()
    runCatching {
        context.contentResolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            cols,
            null,
            null,
            "${MediaStore.MediaColumns.DATE_ADDED} DESC",
        )?.use { c ->
            while (c.moveToNext()) {
                val bucket = c.getString(COL_BUCKET).orEmpty()
                val isCamera = bucket.equals("Camera", ignoreCase = true) || bucket.equals("DCIM", ignoreCase = true)
                val isShot = bucket.contains("screenshot", ignoreCase = true)
                val wanted = (camera && isCamera) || (screenshots && isShot)
                if (wanted) {
                    val uri =
                        ContentUris.withAppendedId(
                            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                            c.getLong(COL_ID),
                        )
                    val taken = c.getLong(COL_TAKEN)
                    val dateMs = if (taken > 0) taken else c.getLong(COL_ADDED) * SECONDS_MS
                    val modified = c.getLong(COL_MODIFIED) * SECONDS_MS
                    out +=
                        ArchiveCandidate(
                            uri = uri.toString(),
                            title = File(c.getString(COL_DATA).orEmpty()).name,
                            sourceKind = ArchiveSourceKind.PHOTO,
                            dateMs = dateMs,
                            modifiedMs = if (modified > 0) modified else dateMs,
                            sizeBytes = c.getLong(COL_SIZE),
                            path = c.getString(COL_DATA),
                        )
                }
            }
        }
    }
    return out
}

/** PDF candidates from the SAF folder the user picked, direct children only. */
private fun pdfCandidates(
    context: Context,
    folderUri: String?,
): List<ArchiveCandidate> {
    if (folderUri.isNullOrBlank()) return emptyList()
    val out = ArrayList<ArchiveCandidate>()
    runCatching {
        val tree = Uri.parse(folderUri)
        val children =
            DocumentsContract.buildChildDocumentsUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val cols =
            arrayOf(
                DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME,
                DocumentsContract.Document.COLUMN_MIME_TYPE,
                DocumentsContract.Document.COLUMN_LAST_MODIFIED,
                DocumentsContract.Document.COLUMN_SIZE,
            )
        context.contentResolver.query(children, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(COL_PDF_NAME).orEmpty()
                val isPdf =
                    c.getString(COL_PDF_MIME) == "application/pdf" || name.endsWith(".pdf", ignoreCase = true)
                if (isPdf) {
                    val docId = c.getString(COL_PDF_ID).orEmpty()
                    val docUri = DocumentsContract.buildDocumentUriUsingTree(tree, docId)
                    val modified = c.getLong(COL_PDF_LAST_MODIFIED)
                    out +=
                        ArchiveCandidate(
                            uri = docUri.toString(),
                            title = name,
                            sourceKind = ArchiveSourceKind.PDF,
                            dateMs = modified,
                            modifiedMs = modified,
                            sizeBytes = c.getLong(COL_PDF_SIZE),
                        )
                }
            }
        }
    }
    return out
}

/** On-device text for one candidate: bundled OCR for a photo, the first PDF pages rendered and OCR'd. */
private fun extractArchiveText(
    context: Context,
    candidate: ArchiveCandidate,
): String? =
    runCatching {
        when (candidate.sourceKind) {
            ArchiveSourceKind.PHOTO -> extractImageText(candidate)
            ArchiveSourceKind.PDF -> extractPdfText(context, candidate)
        }
    }.getOrNull()

private fun extractImageText(candidate: ArchiveCandidate): String? {
    val file = candidate.path?.let(::File)?.takeIf { it.isFile } ?: return null
    // ML Kit recognition is a suspend Task await; the updater's extractor is synchronous, indexing is
    // sequential anyway, and this runs on a background thread (see callers).
    val lines = runBlocking { ocrImageFile(file) }
    // No text is a valid result (the entry still marks the file indexed by fingerprint); only a
    // failure to read the file at all returns null above and is retried next pass.
    return lines.joinToString("\n") { it.text }.trim()
}

private fun extractPdfText(
    context: Context,
    candidate: ArchiveCandidate,
): String? {
    val text = StringBuilder()
    fun read(pdf: PdfRenderer) {
        for (i in 0 until minOf(pdf.pageCount, PDF_INDEX_PAGES)) {
            val bitmap = PdfPages.page(pdf, i)
            val pageText =
                runBlocking { recognize(bitmap) }.joinToString("\n") { it.text }
            bitmap.recycle()
            if (pageText.isNotBlank()) {
                if (text.isNotEmpty()) text.append('\n')
                text.append(pageText)
            }
        }
    }
    val pathFile = candidate.path?.let(::File)?.takeIf { it.isFile }
    if (pathFile != null) {
        PdfPages.open(pathFile) { read(it) }
    } else {
        context.contentResolver.openFileDescriptor(Uri.parse(candidate.uri), "r")?.use { fd ->
            PdfPages.openDescriptor(fd) { read(it) }
        }
    }
    return text.toString().trim()
}
