package dev.clavent.chat

import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction

/** What the user sent, as far as opening it goes. Known from its name, and for the rest from its first bytes. */
enum class SentKind {
    PICTURE,
    VIDEO,
    PDF,
    OFFICE,
    ARCHIVE,
    TEXT,

    /** Kept and passed on, but nobody here can listen to it. */
    SOUND,
    UNKNOWN,
    ;

    companion object {
        private val pictures = setOf("jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "avif", "bmp")
        private val videos = setOf("mp4", "m4v", "mov", "3gp", "3g2", "webm", "mkv", "ts", "avi")
        private val sounds = setOf("mp3", "m4a", "ogg", "oga", "opus", "wav", "flac", "aac", "amr", "wma", "mid")
        private val office = setOf("docx", "docm", "dotx", "xlsx", "xlsm", "pptx", "pptm", "odt", "ods", "odp")

        fun ofName(name: String): SentKind? =
            when (name.substringAfterLast('.', "").lowercase()) {
                in pictures -> PICTURE
                in videos -> VIDEO
                in sounds -> SOUND
                in office -> OFFICE
                "pdf" -> PDF
                "zip" -> ARCHIVE
                else -> null
            }

        fun of(file: File): SentKind {
            ofName(file.name)?.let { return it }
            val head = file.inputStream().use { it.readNBytesUpTo(HEAD) }
            return if (isText(head)) TEXT else UNKNOWN
        }

        /** An ending for a file that came without a telling one: a video shared as "document" must still open as a video. */
        fun ending(mime: String): String? =
            when {
                mime == "application/pdf" -> "pdf"
                mime == "video/quicktime" -> "mov"
                mime.startsWith("video/") -> mime.removePrefix("video/").takeIf { it in videos } ?: "mp4"
                mime == "audio/mpeg" -> "mp3"
                mime.startsWith("audio/") -> mime.removePrefix("audio/").takeIf { it in sounds } ?: "m4a"
                else -> null
            }

        /** Words in UTF-8: no zero bytes, nothing that is not a letter code. A cut last letter counts for nothing. */
        internal fun isText(head: ByteArray): Boolean {
            if (head.any { it == 0.toByte() }) return false
            val decoder = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            for (cut in 0..minOf(LETTER, head.size)) {
                if (runCatching { decoder.reset().decode(ByteBuffer.wrap(head, 0, head.size - cut)) }.isSuccess) return true
                if (head.size < HEAD) return false
            }
            return false
        }

        private const val HEAD = 8_192
        private const val LETTER = 3
    }
}

/** `readNBytes` came to Android only with 13. */
internal fun java.io.InputStream.readNBytesUpTo(most: Int): ByteArray {
    val buf = ByteArray(most)
    var at = 0
    while (at < most) {
        val n = read(buf, at, most - at)
        if (n < 0) break
        at += n
    }
    return buf.copyOf(at)
}
