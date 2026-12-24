package dev.clavent.automation

import dev.clavent.diag.DiagLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** One-time notice for a store whose file was corrupt (report §4.8); shown once, then acknowledged. */
data class CorruptStoreNotice(
    val fileName: String,
    val preservedName: String,
    val restoredFromBackup: Boolean,
)

/**
 * The Y2 discipline for the JSON list stores, shared by tasks and templates: a file that does not decode
 * is never silently read as empty. The corrupt bytes are kept as `<name>.corrupt-<timestamp>` (never
 * overwritten), a valid `<name>.bak` (written by every save) is restored over the primary, and the
 * caller publishes a one-time [CorruptStoreNotice]. Without a valid backup the store reads empty — the
 * preserved file is the user's last copy, and the notice says so.
 *
 * Review hardening: the corrupt file is moved aside by rename (copy+delete only after a verified copy,
 * never a blind delete); an IOException while reading is transient, not corruption, and leaves the file
 * untouched; a .bak whose restore write fails still yields its data, and the .bak is never overwritten
 * until a primary that decodes cleanly has been re-established.
 */
internal class CorruptJsonRecovery<T>(
    private val decode: (String) -> List<T>,
    private val encode: (List<T>) -> String,
) {
    @Volatile private var lastPreservedName: String? = null

    fun readList(
        file: File,
        now: Instant,
        notice: MutableStateFlow<CorruptStoreNotice?>,
    ): List<T> {
        if (!file.exists()) return restoreMissingPrimary(file, notice)
        return try {
            decode(file.readText())
        } catch (primary: SerializationException) {
            recover(file, now, primary, notice)
        } catch (primary: IOException) {
            DiagLog.error(
                file.nameWithoutExtension,
                "${file.name} unreadable (IO); left untouched for a later retry",
                primary,
            )
            emptyList()
        }
    }

    /** Writes the primary, then mirrors it to .bak only once the just-written primary decodes cleanly. */
    fun saveList(
        file: File,
        list: List<T>,
    ) {
        val text = encode(list)
        writeAtomic(file, text)
        val primaryOk = runCatching { decode(file.readText()) }.isSuccess
        if (primaryOk) runCatching { writeAtomic(backupOf(file), text) }
    }

    /**
     * The primary is gone but a .bak remains (its restore write failed earlier, or it was deleted):
     * decode the backup and try to re-establish the primary. The data is returned either way.
     */
    private fun restoreMissingPrimary(
        file: File,
        notice: MutableStateFlow<CorruptStoreNotice?>,
    ): List<T> {
        val backup = backupOf(file)
        val restored = if (backup.exists()) decodeBackup(backup) else null
        if (restored != null) {
            runCatching { writeAtomic(file, encode(restored)) }
            lastPreservedName?.let { notice.value = CorruptStoreNotice(file.name, it, true) }
        }
        return restored ?: emptyList()
    }

    private fun recover(
        file: File,
        now: Instant,
        primary: Exception,
        notice: MutableStateFlow<CorruptStoreNotice?>,
    ): List<T> {
        val preserved = preserveCorrupt(file, now)
        DiagLog.error(
            file.nameWithoutExtension,
            "${file.name} unreadable; kept as ${preserved?.name ?: file.name}",
            primary,
        )
        if (preserved == null) {
            // Could not move the corrupt file aside: it is still the only copy — never restore over it.
            notice.value = CorruptStoreNotice(file.name, file.name, false)
            return emptyList()
        }
        lastPreservedName = preserved.name
        val restored = decodeBackup(backupOf(file))
        if (restored != null) {
            // Best effort: if this write fails the data is still returned and .bak stays intact; a later
            // read re-establishes the primary from the same .bak (see restoreMissingPrimary).
            runCatching { writeAtomic(file, encode(restored)) }
        }
        notice.value = CorruptStoreNotice(file.name, preserved.name, restored != null)
        return restored ?: emptyList()
    }

    private fun decodeBackup(backup: File): List<T>? = runCatching { decode(backup.readText()) }.getOrNull()

    companion object {
        private val TIMESTAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)

        fun backupOf(file: File): File = File(file.parentFile, file.name + ".bak")

        /**
         * Moves [file] aside to `<name>.corrupt-<timestamp>` by rename; on failure copies and deletes the
         * original only after the copy is verified complete. Returns null when neither worked — the
         * caller must then leave the original file exactly as it is.
         */
        private fun preserveCorrupt(
            file: File,
            now: Instant,
        ): File? {
            val stamp = TIMESTAMP.format(now)
            var preserved = File(file.parentFile, "${file.name}.corrupt-$stamp")
            var suffix = 1
            while (preserved.exists()) {
                preserved = File(file.parentFile, "${file.name}.corrupt-$stamp-${suffix++}")
            }
            if (file.renameTo(preserved)) return preserved
            return try {
                file.copyTo(preserved)
                if (preserved.exists() && preserved.length() == file.length()) {
                    file.delete()
                    preserved
                } else {
                    preserved.delete()
                    null
                }
            } catch (e: IOException) {
                DiagLog.error("corrupt", "preserve copy failed for ${file.name}", e)
                runCatching { preserved.delete() }
                null
            }
        }

        private fun writeAtomic(
            target: File,
            text: String,
        ) {
            target.parentFile?.mkdirs()
            val tmp = File(target.parentFile, ".${target.name}.tmp")
            tmp.writeText(text)
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
        }
    }
}
