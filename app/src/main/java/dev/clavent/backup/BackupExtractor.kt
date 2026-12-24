package dev.clavent.backup

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/** Zip extraction with the size cap (ADR-0062); every target goes through [BackupArchive.safeResolve]. */
object BackupExtractor {
    private const val BUFFER_BYTES = 8192

    fun extract(
        zipFile: File,
        destDir: File,
    ) {
        destDir.mkdirs()
        var total = 0L
        ZipFile(zipFile).use { zip ->
            val entries = zip.entries().toList()
            for (entry in entries) {
                total += extractOne(zip, entry, destDir)
                if (total > BackupArchive.MAX_EXTRACT_BYTES) {
                    throw BackupException(BackupFailure.INVALID_ARCHIVE, "archive is too large")
                }
            }
        }
    }

    private fun extractOne(
        zip: ZipFile,
        entry: ZipEntry,
        destDir: File,
    ): Long {
        if (entry.isDirectory) {
            BackupArchive.safeResolve(destDir, entry.name).mkdirs()
            return 0L
        }
        return copyEntry(zip, entry.name, destDir)
    }

    private fun copyEntry(
        zip: ZipFile,
        name: String,
        destDir: File,
    ): Long {
        val target = BackupArchive.safeResolve(destDir, name)
        target.parentFile?.mkdirs()
        zip.getInputStream(zip.getEntry(name)).use { input ->
            target.outputStream().buffered().use { out -> return copyStream(input, out) }
        }
    }

    private fun copyStream(
        input: InputStream,
        out: OutputStream,
    ): Long {
        var total = 0L
        val buffer = ByteArray(BUFFER_BYTES)
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            out.write(buffer, 0, read)
            total += read
        }
        return total
    }
}
