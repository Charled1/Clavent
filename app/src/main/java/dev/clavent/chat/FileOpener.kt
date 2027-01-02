package dev.clavent.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.util.Base64
import dev.clavent.brain.SentFile
import dev.clavent.brain.SentPicture
import dev.clavent.mcp.ImageContent
import dev.clavent.mcp.untrusted
import dev.clavent.tools.media.PdfPages
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale

/**
 * Turns a sent file into what a model can take: pictures as they are, a video as moments of it, a PDF as its pages,
 * papers and text as their words. Each step of a job asks again, so what was opened last stays at hand.
 */
class FileOpener(private val context: Context) {
    private val uploads = File(context.filesDir, "home/uploads")
    private val one = Mutex()
    private val ready =
        object : LinkedHashMap<String, SentFile>(0, LOAD, true) {
            // What the largest request holds, not more: these are whole pictures in memory.
            override fun removeEldestEntry(eldest: Map.Entry<String, SentFile>?) = size > 1 && values.sumOf { f -> f.pictures.sumOf { it.data.length } } > KEPT
        }

    suspend fun open(name: String): SentFile? {
        val file = Attachments.restorable(listOf(name), uploads).singleOrNull() ?: return null
        return withContext(Dispatchers.IO) {
            one.withLock {
                val key = "$name ${file.length()} ${file.lastModified()}"
                ready[key] ?: read(file).also { ready[key] = it }
            }
        }
    }

    /** A picture anywhere the agent may read, made small enough to send. */
    fun shown(file: File): ImageContent? = runCatching { picture(file) }.getOrNull()?.let { ImageContent(it.mime, it.data) }

    private fun read(file: File): SentFile {
        val where = "path: ${file.path}. "
        val opened =
            try {
                when (SentKind.of(file)) {
                    SentKind.PICTURE -> SentFile("A picture.", listOf(picture(file)))
                    SentKind.VIDEO -> video(file)
                    SentKind.PDF -> pdf(file)
                    SentKind.OFFICE -> OfficeText.read(file)?.let { words(file, it) } ?: NOTHING
                    SentKind.ARCHIVE -> OfficeText.listing(file)?.let { SentFile("An archive; only the names in it are shown:\n" + untrusted(file.name, it)) } ?: NOTHING
                    SentKind.TEXT -> words(file, file.reader().use { r -> CharArray(TEXT + 1).let { b -> String(b, 0, r.read(b, 0, b.size).coerceAtLeast(0)) } })
                    SentKind.SOUND -> SentFile("A sound file. You cannot hear it; say so to the user plainly.")
                    SentKind.UNKNOWN -> NOTHING
                }
            } catch (_: Exception) {
                NOTHING
            } catch (_: OutOfMemoryError) {
                SentFile("Too large to open on this phone. Say so to the user plainly.")
            }
        return SentFile(where + opened.text, opened.pictures)
    }

    private fun words(
        file: File,
        text: String,
    ): SentFile {
        val more = if (text.length > TEXT) "\nOnly the first $TEXT characters are shown; read the rest from the path if it is needed." else ""
        return SentFile("Its text:\n" + untrusted(file.name, text.take(TEXT)) + more)
    }

    private fun picture(file: File): SentPicture =
        coded(
            ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { d, info, _ ->
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > SIDE) d.setTargetSize((info.size.width * SIDE / longest).coerceAtLeast(1), (info.size.height * SIDE / longest).coerceAtLeast(1))
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            },
        )

    private fun video(file: File): SentFile {
        val r = MediaMetadataRetriever()
        try {
            r.setDataSource(file.path)
            val ms = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
            val times = moments(ms)
            val shots =
                times.mapNotNull { at ->
                    r.getScaledFrameAtTime(at * 1_000, MediaMetadataRetriever.OPTION_CLOSEST, FRAME, FRAME)?.let { at to coded(it) }
                }
            if (shots.isEmpty()) return NOTHING
            return SentFile(
                "A video of ${clock(ms)}, shown as ${shots.size} still moments in order, at ${shots.joinToString { clock(it.first) }}. " +
                    "You see only these moments and cannot hear its sound; when the answer may depend on what lies between them or on the sound, say so.",
                shots.map { it.second },
            )
        } finally {
            r.release()
        }
    }

    private fun pdf(file: File): SentFile =
        PdfPages.open(file) { doc: PdfRenderer ->
            val shown = minOf(doc.pageCount, PAGES)
            val more = if (doc.pageCount > shown) " Only the first $shown are shown; tell the user that." else ""
            SentFile("A PDF of ${doc.pageCount} pages, shown as pictures of them.$more", List(shown) { coded(PdfPages.page(doc, it, PAGE)) })
        }

    private fun coded(b: Bitmap): SentPicture {
        val bytes = ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, QUALITY, it) }.toByteArray()
        b.recycle()
        return SentPicture("image/jpeg", Base64.encodeToString(bytes, Base64.NO_WRAP))
    }

    companion object {
        private val NOTHING = SentFile("It could not be opened here (a kind Clavent does not know, or a damaged or locked file). Say so to the user plainly; do not guess what is in it.")
        private const val LOAD = 0.75f
        private const val KEPT = 16_000_000
        private const val TEXT = 60_000
        private const val SIDE = 1568
        private const val PAGE = 1400
        private const val PAGES = 12
        private const val FRAME = 768
        private const val FRAMES = 12
        private const val QUALITY = 80

        /** Moments of a video of [ms], the middle of as many equal pieces: one per second, twelve at most. */
        internal fun moments(ms: Long): List<Long> {
            val n = (ms / 1_000).coerceIn(1, FRAMES.toLong()).toInt()
            return List(n) { ms * (2L * it + 1) / (2L * n) }
        }

        internal fun clock(ms: Long): String = String.format(Locale.ROOT, "%d:%02d", ms / 60_000, ms / 1_000 % 60)
    }
}
