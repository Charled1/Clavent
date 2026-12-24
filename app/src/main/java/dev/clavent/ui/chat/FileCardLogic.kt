package dev.clavent.ui.chat

import java.io.File
import java.text.NumberFormat
import java.util.Locale
import java.util.zip.ZipFile

/** Stitch 40: what kind of file card a tool-written file gets, from its name and MIME type. */
enum class FileKind { SPREADSHEET, PDF, ARCHIVE, VIDEO, IMAGE, DOCUMENT, TEXT, GENERIC }

private val SPREADSHEET_EXTS = setOf("xlsx", "csv", "ods")
private val ARCHIVE_EXTS = setOf("zip", "tar", "gz", "tgz", "7z", "rar", "jar")
private val IMAGE_EXTS = setOf("png", "jpg", "jpeg", "webp", "gif", "bmp", "avif")
private val VIDEO_EXTS = setOf("mp4", "webm", "mov", "mkv", "3gp")
private val DOCUMENT_EXTS = setOf("docx", "pptx", "odt", "odp", "rtf")
private val TEXT_EXTS = setOf("txt", "log", "md", "json", "xml", "yaml", "yml")

private const val SIZE_DIVISOR = 1024.0
private const val SIZE_PROMOTE_THRESHOLD = 1023.5
private const val ONE_FRACTION_BELOW = 10.0
private const val MILLIS_PER_SECOND = 1000L
private const val SECONDS_PER_MINUTE = 60L
private const val SECONDS_PER_HOUR = 3600L

/** The card kind for [fileName] (real extension first, MIME type as the fallback). */
fun fileKindOf(
    fileName: String,
    mime: String,
): FileKind {
    val ext = fileName.substringAfterLast('.', "").lowercase()
    kindByExtension(ext)?.let { return it }
    return kindByMime(mime.lowercase())
}

private fun kindByExtension(ext: String): FileKind? =
    when (ext) {
        "pdf" -> FileKind.PDF
        in SPREADSHEET_EXTS -> FileKind.SPREADSHEET
        in ARCHIVE_EXTS -> FileKind.ARCHIVE
        in IMAGE_EXTS -> FileKind.IMAGE
        in VIDEO_EXTS -> FileKind.VIDEO
        in DOCUMENT_EXTS -> FileKind.DOCUMENT
        in TEXT_EXTS -> FileKind.TEXT
        else -> null
    }

private fun kindByMime(mime: String): FileKind =
    when {
        mime == "application/pdf" -> FileKind.PDF
        mime.contains("spreadsheet") -> FileKind.SPREADSHEET
        mime.contains("zip") || mime.contains("tar") -> FileKind.ARCHIVE
        mime.startsWith("image/") -> FileKind.IMAGE
        mime.startsWith("video/") -> FileKind.VIDEO
        mime.contains("word") || mime.contains("presentation") -> FileKind.DOCUMENT
        mime.startsWith("text/") || mime == "application/json" -> FileKind.TEXT
        else -> FileKind.GENERIC
    }

/** The file's real extension, uppercased for the metadata row; null when the name has none. */
fun fileTypeLabel(fileName: String): String? {
    val ext = fileName.substringAfterLast('.', "")
    return ext.takeIf { it.isNotEmpty() && it != fileName }?.uppercase(Locale.ROOT)
}

/** A human size in the given locale ("12 KB", Turkish "1,5 KB"); a negative reads as empty. */
fun formatFileSize(
    bytes: Long,
    locale: Locale,
): String {
    val units = listOf("B", "KB", "MB", "GB", "TB")
    var value = bytes.coerceAtLeast(0).toDouble()
    var unit = 0
    while (value >= SIZE_PROMOTE_THRESHOLD && unit < units.lastIndex) {
        value /= SIZE_DIVISOR
        unit++
    }
    if (unit == 0) return "${value.toLong()} B"
    val format =
        NumberFormat.getNumberInstance(locale).apply {
            maximumFractionDigits = if (value < ONE_FRACTION_BELOW) 1 else 0
            minimumFractionDigits = 0
            isGroupingUsed = false
        }
    return "${format.format(value)} ${units[unit]}"
}

/** A video duration as "0:42" / "1:01:01"; null for a negative (unknown) duration. */
fun formatVideoDuration(durationMs: Long): String? {
    if (durationMs < 0) return null
    val totalSeconds = durationMs / MILLIS_PER_SECOND
    val hours = totalSeconds / SECONDS_PER_HOUR
    val minutes = (totalSeconds % SECONDS_PER_HOUR) / SECONDS_PER_MINUTE
    val seconds = totalSeconds % SECONDS_PER_MINUTE
    return if (hours > 0) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
}

/** The file's real parent folder for the card footer ("Download/Clavent" under /sdcard). */
fun displayParentPath(path: String): String {
    val parent = path.replace('\\', '/').substringBeforeLast('/', "")
    if (parent.isEmpty()) return ""
    return parent.removePrefix("/sdcard/").removePrefix("/").trimEnd('/')
}

/** One non-directory entry of an archive: its real name and uncompressed size. */
data class ArchiveEntry(
    val name: String,
    val size: Long,
)

/** The archive's real entries, or null when it cannot be read as one. */
fun listArchiveEntries(file: File): List<ArchiveEntry>? =
    runCatching {
        ZipFile(file).use { zip ->
            zip.entries().toList().filter { !it.isDirectory }.map { ArchiveEntry(it.name, it.size) }
        }
    }.getOrNull()

/** How many files the archive really holds, or null when it cannot be read as one. */
fun archiveEntryCount(file: File): Int? = listArchiveEntries(file)?.size
