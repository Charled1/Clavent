package dev.clavent.backup

import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/**
 * The zip inside the encrypted container (ADR-0062): layout, manifest reading, and extraction
 * that refuses every path escape. Extraction only ever writes below the staging directory.
 */
object BackupArchive {
    const val ENTRY_MANIFEST = "manifest.json"
    const val ENTRY_PORTABLE = "portable.json"
    const val DIR_DATABASES = "databases"
    const val DIR_PREFS = "shared_prefs"
    const val DIR_FILES = "files"
    const val USER_VERSION_OFFSET = 60
    const val MAX_EXTRACT_BYTES = 4_000_000_000L
    private const val SQLITE_SIGNATURE = "SQLite format 3"
    private const val ZERO_BYTE = 0
    private const val INT_BYTES = 4
    private const val BITS_PER_BYTE = 8
    private const val BYTE_MASK = 0xff

    /**
     * The SQLite `user_version` from the file header (bytes 60-63, big-endian):
     * the schema version Room opened this copy at.
     */
    fun sqliteUserVersion(file: File): Int {
        val head = ByteArray(USER_VERSION_OFFSET + INT_BYTES)
        var read = 0
        file.inputStream().buffered().use { stream ->
            while (read < head.size) {
                val step = stream.read(head, read, head.size - read)
                if (step < 0) break
                read += step
            }
        }
        val signature = SQLITE_SIGNATURE.toByteArray(Charsets.US_ASCII)
        val signatureOk =
            head.copyOfRange(0, signature.size).contentEquals(signature) && head[signature.size] == ZERO_BYTE.toByte()
        if (read < head.size || !signatureOk) invalid(BackupFailure.INVALID_ARCHIVE, "not a SQLite database")
        val versionBytes = head.copyOfRange(USER_VERSION_OFFSET, head.size)
        return versionBytes.fold(0) { acc, byte -> (acc shl BITS_PER_BYTE) or (byte.toInt() and BYTE_MASK) }
    }

    fun writeZip(
        out: File,
        manifest: BackupManifest,
        entries: List<Pair<File, String>>,
    ) {
        out.parentFile?.mkdirs()
        out.outputStream().buffered().use { stream ->
            ZipOutputStream(stream).use { zip ->
                zip.putEntry(ENTRY_MANIFEST, BackupManifest.encode(manifest).toByteArray(Charsets.UTF_8))
                writeEntries(zip, entries)
            }
        }
    }

    private fun writeEntries(
        zip: ZipOutputStream,
        entries: List<Pair<File, String>>,
    ) {
        entries.sortedBy { it.second }.forEach { (file, name) ->
            requireEntryName(name)
            zip.putNextEntry(ZipEntry(name))
            file.inputStream().buffered().use { input -> input.copyTo(zip) }
            zip.closeEntry()
        }
    }

    fun readManifest(zipFile: File): BackupManifest {
        val text =
            try {
                ZipFile(zipFile).use { zip ->
                    val entry =
                        zip.getEntry(ENTRY_MANIFEST) ?: invalid(BackupFailure.INVALID_ARCHIVE, "manifest is missing")
                    zip.getInputStream(entry).readBytes().toString(Charsets.UTF_8)
                }
            } catch (e: IOException) {
                invalid(BackupFailure.INVALID_ARCHIVE, "archive cannot be read", e)
            }
        return try {
            BackupManifest.decode(text)
        } catch (e: SerializationException) {
            invalid(BackupFailure.INVALID_ARCHIVE, "manifest cannot be read", e)
        }
    }

    fun entryNames(zipFile: File): List<String> =
        try {
            ZipFile(zipFile).use { zip -> zip.entries().toList().filterNot { it.isDirectory }.map { it.name } }
        } catch (e: IOException) {
            invalid(BackupFailure.INVALID_ARCHIVE, "archive cannot be read", e)
        }

    /**
     * The file [entry] would land on below [root]: refuses absolute paths and `..`
     * segments, and anything whose canonical path leaves the root.
     */
    fun safeResolve(
        root: File,
        entry: String,
    ): File {
        requireEntryName(entry)
        val rootFile = root.canonicalFile
        val target = File(rootFile, entry).canonicalFile
        val inside = target.path == rootFile.path || target.path.startsWith(rootFile.path + File.separator)
        if (!inside) invalid(BackupFailure.INVALID_ARCHIVE, "archive entry escapes its directory")
        return target
    }

    private fun requireEntryName(entry: String) {
        val parts = entry.trimEnd('/').split('/')
        val badSegment = parts.any { it.isEmpty() || it == ".." || it == "." }
        val bad = entry.isBlank() || entry.startsWith("/") || entry.contains('\\') || badSegment
        if (bad) invalid(BackupFailure.INVALID_ARCHIVE, "unsafe archive entry name")
    }

    private fun invalid(
        failure: BackupFailure,
        message: String,
        cause: Throwable? = null,
    ): Nothing = throw BackupException(failure, message, cause)
}

/** A zip entry with [data] as its content. */
private fun ZipOutputStream.putEntry(
    name: String,
    data: ByteArray,
) {
    putNextEntry(java.util.zip.ZipEntry(name))
    write(data)
    closeEntry()
}
