package dev.clavent.chat

import android.content.Context
import android.graphics.Bitmap
import android.graphics.ImageDecoder
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Base64
import dev.clavent.R
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * Chat attachments: every file is copied to files/home/uploads, where the dsh engine reads it by path;
 * images are also sent inline, downscaled, so the engine sees them directly.
 */
class Attachments(private val context: Context) {
    fun import(uri: Uri): Attachment {
        val resolver = context.contentResolver
        val mime = resolver.getType(uri).orEmpty()
        val name = displayName(uri) ?: "dosya-${System.currentTimeMillis()}"
        val dir = File(context.filesDir, "home/uploads").apply { mkdirs() }
        val target = uniqueFile(dir, uploadName(name, mime))
        val most = if (SentKind.ofName(target.name) == SentKind.VIDEO) MAX_VIDEO else MAX_BYTES
        // Asked before the copy: a phone filled to the brim by a video stops working well beyond this app.
        val room = dir.usableSpace - SPARE
        var size = 0L
        try {
            val stream =
                resolver.openInputStream(uri) ?: throw IllegalStateException(context.getString(R.string.attach_unreadable))
            stream.use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        size += n
                        check(size <= most) { context.getString(R.string.attach_too_big, (most / MB).toInt()) }
                        check(size <= room) { context.getString(R.string.attach_no_room) }
                        out.write(buf, 0, n)
                    }
                }
            }
        } catch (e: Exception) {
            target.delete()
            throw e
        }
        val image =
            if (mime.startsWith("image/")) runCatching { inlineImage(ImageDecoder.createSource(resolver, uri)) }.getOrNull() else null
        return Attachment(target.name, target.path, image)
    }

    /**
     * Attachments picked before the activity was recreated: only their names survive in the saved
     * state; the files are still in uploads, and an image's inline copy is made again from the file.
     */
    fun restore(names: List<String>): List<Attachment> =
        restorable(names, File(context.filesDir, "home/uploads")).map { file ->
            val image = imageMime(file.name)?.let { runCatching { inlineImage(ImageDecoder.createSource(file)) }.getOrNull() }
            Attachment(file.name, file.path, image)
        }

    private fun inlineImage(source: ImageDecoder.Source): Pair<String, String> {
        val src =
            ImageDecoder.decodeBitmap(source) { d, info, _ ->
                val longest = maxOf(info.size.width, info.size.height)
                if (longest > MAX_SIDE) {
                    val k = MAX_SIDE.toFloat() / longest
                    d.setTargetSize((info.size.width * k).toInt(), (info.size.height * k).toInt())
                }
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
            }
        val bytes = ByteArrayOutputStream().also { src.compress(Bitmap.CompressFormat.JPEG, 85, it) }.toByteArray()
        return "image/jpeg" to Base64.encodeToString(bytes, Base64.NO_WRAP)
    }

    private fun displayName(uri: Uri): String? =
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }

    companion object {
        private const val MB = 1024L * 1024
        private const val MAX_BYTES = 100 * MB

        /** A minute of a phone's best film is larger than any paper. */
        private const val MAX_VIDEO = 1024 * MB
        private const val SPARE = 300 * MB
        private const val MAX_SIDE = 1568

        /** Saved names that are plain file names of files still in [uploads]; anything else (a path, "..") is dropped. */
        fun restorable(
            names: List<String>,
            uploads: File,
        ): List<File> =
            names.filter { it.isNotEmpty() && it != "." && it != ".." && File(it).name == it && '/' !in it && '\\' !in it }
                .map { File(uploads, it) }
                .filter(File::isFile)

        /** The image type of an uploaded file by its name, for the inline copy; null for other files. */
        fun imageMime(name: String): String? =
            when (name.substringAfterLast('.', "").lowercase()) {
                "jpg", "jpeg" -> "image/jpeg"
                "png" -> "image/png"
                "webp" -> "image/webp"
                "gif" -> "image/gif"
                "heic", "heif" -> "image/heif"
                "avif" -> "image/avif"
                "bmp" -> "image/bmp"
                else -> null
            }

        fun sanitize(name: String): String = name.replace(Regex("[^A-Za-z0-9._-]"), "_").trim('.', '_').ifEmpty { "dosya" }.take(80)

        /**
         * The name a picked file is kept under. A picture always keeps an ending that says it is one: a long name loses its
         * middle, not its ending, and a picture shared without an ending gets the one of its type.
         */
        fun uploadName(
            name: String,
            mime: String,
        ): String {
            val ending = name.substringAfterLast('.', "").takeIf { it.length in 1..5 && it.all(Char::isLetterOrDigit) }
            val clean = if (ending == null) sanitize(name) else sanitize(name.substringBeforeLast('.')).take(74) + "." + sanitize(ending)
            if (!mime.startsWith("image/") && SentKind.ofName(clean) == null) return SentKind.ending(mime)?.let { clean.take(74) + "." + it } ?: clean
            if (!mime.startsWith("image/") || imageMime(clean) != null) return clean
            val type = mime.removePrefix("image/").replace("jpeg", "jpg")
            return if (imageMime("x.$type") == null) clean else clean.take(74) + "." + type
        }

        fun uniqueFile(
            dir: File,
            name: String,
        ): File {
            var f = File(dir, name)
            var i = 1
            val base = name.substringBeforeLast('.')
            val ext = name.substringAfterLast('.', "")
            while (f.exists()) f = File(dir, if (ext.isEmpty()) "$base-${i++}" else "$base-${i++}.$ext")
            return f
        }

        /** Text appended to the user message so the engine knows where the files are. */
        fun note(list: List<Attachment>): String =
            if (list.isEmpty()) {
                ""
            } else {
                "\n\n" +
                    list.joinToString("\n") {
                        "[Ek: ${it.dshPath}]"
                    }
            }
    }
}
