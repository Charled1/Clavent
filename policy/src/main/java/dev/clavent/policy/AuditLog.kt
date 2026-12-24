package dev.clavent.policy

import java.io.File
import java.time.Instant

/**
 * On-device audit log (CLAUDE.md rule 6: the one log that may hold command text; it never leaves the phone).
 * `<filesDir>/logs/audit.log`, one timestamped line per decision; past [maxBytes] the file moves to `audit.log.1`.
 */
class AuditLog(
    private val file: File,
    private val maxBytes: Long = 1_000_000,
    private val now: () -> Instant = Instant::now,
) {
    @Synchronized
    fun write(line: String) {
        file.parentFile?.mkdirs()
        if (file.length() > maxBytes) {
            val old = File(file.parentFile, file.name + ".1")
            old.delete()
            file.renameTo(old)
        }
        // One line per entry: a newline inside the text cannot forge another entry.
        file.appendText("${now()} ${line.replace('\n', ' ').replace('\r', ' ')}\n")
    }
}
