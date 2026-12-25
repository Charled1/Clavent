package dev.clavent.memory

import dev.clavent.tools.notify.NotificationEntry
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * One-time move of the Obsidian notes (ADR-0013) into Room (ADR-0035), and the upkeep of the copies left behind.
 *
 * Screens are added per day without duplicates (same time, app, title and text), so captures written since the update,
 * or by a half-finished earlier run, never hide the old ones. Notifications move one by one without duplicates
 * (G1/D9), so a crash mid-import resumes instead of losing the rest. When a vault folder exists but cannot be listed
 * (no storage permission), or no vault folder exists yet, nothing moves and no marker is written, so the next start
 * tries again; a failed screen/digest/notification write stops the run the same way. The old files follow the user's
 * retention ([pruneLegacy]) and deletes ([deleteLegacyDay], [wipeLegacy]); a wipe also writes the marker so deleted
 * data never comes back.
 */
class VaultMigration(
    private val legacyScreen: VaultStore,
    private val legacyNotifications: NotificationLog,
    private val legacyDigests: FileDigestStore,
    private val legacyDirs: List<File>,
    private val screen: ScreenNotes,
    private val notifications: NotificationHistory,
    private val digests: DigestStore,
    private val markerFile: File,
    private val startedAt: () -> Instant,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) {
    /** True when the move is done (now or earlier); false when it must be tried again later. */
    @Synchronized
    fun run(): Boolean {
        if (markerFile.isFile) return true
        if (legacyDirs.any { it.exists() && it.listFiles() == null }) return false
        // G1/D9: a vault that does not exist yet may appear later (first Obsidian sync);
        // marking done now would skip it forever, so retry on the next start instead.
        if (legacyDirs.none { it.exists() }) return false
        for (day in legacyScreen.days().sorted()) {
            val present = screen.read(day).map { key(it) }.toHashSet()
            for (e in legacyScreen.read(day)) {
                if (!present.add(key(e))) continue
                val time = runCatching { LocalTime.parse(e.time) }.getOrNull() ?: continue
                val capture =
                    VaultStore.Capture(day.atTime(time).atZone(zone()).toInstant().toEpochMilli(), e.app, e.title, e.text)
                // A failed write stops the run unmarked (audit): the retry imports the rest
                // without duplicating what already landed.
                if (!screen.append(capture)) return false
            }
        }
        for (d in legacyDigests.all()) {
            if (digests.has(d.date)) continue
            if (runCatching { digests.write(d.date, d.note) }.isFailure) return false
        }
        // Per-entry dedup (G1/D9): a crash mid-import resumes with only the missing ones
        // instead of the old all-or-nothing gate losing the remainder forever.
        val presentNotifications =
            notifications.recent(startedAt(), hours = TEN_YEARS_HOURS).map { notificationKey(it) }.toHashSet()
        for ((e, label) in legacyNotifications.all()) {
            if (!presentNotifications.add(notificationKey(e))) continue
            if (!notifications.append(e, label)) return false
        }
        mark()
        return true
    }

    /** Applies the user's retention to the old files too. */
    @Synchronized
    fun pruneLegacy(
        keepDays: Int,
        today: LocalDate,
    ) {
        legacyScreen.prune(keepDays, today)
        legacyNotifications.prune(keepDays, today)
        legacyDigests.prune(keepDays, today)
    }

    /** "Delete today" also removes that day's old screen note and summary. */
    @Synchronized
    fun deleteLegacyDay(date: LocalDate) {
        legacyScreen.deleteDay(date)
        legacyDigests.delete(date)
    }

    /** "Delete all" also removes the old copies, and nothing is imported afterwards. */
    @Synchronized
    fun wipeLegacy() {
        legacyScreen.deleteAll()
        legacyNotifications.deleteAll()
        legacyDigests.deleteAll()
        mark()
    }

    private fun key(e: VaultStore.Entry) = listOf(e.time, e.app, e.title, e.text.trim())

    /** Identity of a notification across the file and Room stores (same normalizing/truncation as Room). */
    private fun notificationKey(e: NotificationEntry): List<Any> = listOf(e.postTime, e.packageName, oneLine(e.title, 150), oneLine(e.text, 300))

    private fun oneLine(
        s: String,
        max: Int,
    ): String = s.replace(Regex("\\s+"), " ").trim().take(max)

    private fun mark() {
        if (markerFile.isFile) return
        markerFile.parentFile?.mkdirs()
        val tmp = File.createTempFile(".vault-migration", ".tmp", markerFile.parentFile)
        tmp.writeText("migrated-from-obsidian-vault\n")
        Files.move(tmp.toPath(), markerFile.toPath(), StandardCopyOption.REPLACE_EXISTING)
    }

    private companion object {
        const val TEN_YEARS_HOURS = 24L * 3650
    }
}
