package dev.clavent.memory

import dev.clavent.tools.notify.NotificationEntry
import java.io.File
import java.time.Instant
import java.time.LocalDate

/**
 * Screen memory storage (ADR-0013 capture rules, ADR-0035 storage). Production uses the Room store; [VaultStore] (the
 * old Markdown notes) is only read once by the migration.
 */
interface ScreenNotes {
    fun append(c: VaultStore.Capture): Boolean

    fun writable(): Boolean

    /** Days that have records, newest first. */
    fun days(): List<LocalDate>

    /** Records of one day in the order they were written. */
    fun read(date: LocalDate): List<VaultStore.Entry>

    /** Records matching every word of [query], newest first; an empty query lists the range. */
    fun search(
        query: String,
        app: String? = null,
        since: LocalDate? = null,
        until: LocalDate? = null,
        limit: Int = 20,
    ): List<VaultStore.Entry>

    /** Deletes records older than [keepDays] days (0 = keep forever). */
    fun prune(
        keepDays: Int,
        today: LocalDate = LocalDate.now(),
    ): Int

    fun deleteDay(date: LocalDate): Boolean

    fun deleteAll(): Int
}

/** Notification history (ADR-0013 "Bildirim geçmişi"): lets suggestion cards survive a restart. */
interface NotificationHistory {
    fun append(
        e: NotificationEntry,
        label: String,
    ): Boolean

    /** Notifications of the last [hours] hours up to [now], oldest first. */
    fun recent(
        now: Instant,
        hours: Long = 24,
    ): List<NotificationEntry>

    fun prune(
        keepDays: Int,
        today: LocalDate,
    ): Int
}

/** One day's summary note (Markdown text). */
data class Digest(val date: LocalDate, val note: String)

/** Daily summaries written by [DailyDigest]. */
interface DigestStore {
    fun has(date: LocalDate): Boolean

    fun read(date: LocalDate): String?

    fun write(
        date: LocalDate,
        note: String,
    )

    fun latest(): Digest?

    /** Summaries matching every word of [query], newest first. */
    fun search(
        query: String,
        since: LocalDate? = null,
        until: LocalDate? = null,
        limit: Int = 5,
    ): List<Digest>

    fun all(): List<Digest>
}

/** The old summaries folder (`Özetler/YYYY-MM-DD özet.md`): read by the migration and used by JVM tests. */
class FileDigestStore(private val dir: () -> File) : DigestStore {
    private fun file(date: LocalDate) = File(dir(), "$date özet.md")

    override fun has(date: LocalDate) = file(date).isFile

    override fun read(date: LocalDate): String? = file(date).takeIf { it.isFile }?.let { runCatching { it.readText() }.getOrNull() }

    override fun write(
        date: LocalDate,
        note: String,
    ) {
        file(date).apply { parentFile?.mkdirs() }.writeText(note)
    }

    override fun latest(): Digest? = all().maxByOrNull { it.date }

    override fun search(
        query: String,
        since: LocalDate?,
        until: LocalDate?,
        limit: Int,
    ): List<Digest> {
        val words = VaultStore.fold(query).split(Regex("\\s+")).filter { it.isNotEmpty() }
        return all().sortedByDescending { it.date }
            .filter { (since == null || it.date >= since) && (until == null || it.date <= until) }
            .filter { d -> VaultStore.fold(d.note).let { hay -> words.all { it in hay } } }
            .take(limit)
    }

    fun delete(date: LocalDate): Boolean = file(date).delete()

    /** Deletes summaries older than [keepDays] days (0 = keep forever). */
    fun prune(
        keepDays: Int,
        today: LocalDate,
    ): Int = if (keepDays <= 0) 0 else all().count { it.date < today.minusDays(keepDays.toLong()) && delete(it.date) }

    fun deleteAll(): Int = all().count { delete(it.date) }

    override fun all(): List<Digest> =
        dir().listFiles().orEmpty().mapNotNull { f ->
            val date = NAME.matchEntire(f.name)?.let { runCatching { LocalDate.parse(it.groupValues[1]) }.getOrNull() }
            date?.let { d -> read(d)?.let { Digest(d, it) } }
        }

    private companion object {
        val NAME = Regex("""(\d{4}-\d{2}-\d{2}) özet\.md""")
    }
}
