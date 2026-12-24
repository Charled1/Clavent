package dev.clavent.memory.db

import dev.clavent.memory.Digest
import dev.clavent.memory.DigestStore
import dev.clavent.memory.NotificationHistory
import dev.clavent.memory.ScreenNotes
import dev.clavent.memory.VaultStore
import dev.clavent.tools.notify.NotificationEntry
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val FIRST_DAY = LocalDate.of(1, 1, 1)
private val LAST_DAY = LocalDate.of(9999, 12, 31)
private val TIME = DateTimeFormatter.ofPattern("HH:mm")

private fun oneLine(
    s: String,
    max: Int,
) = s.replace(Regex("\\s+"), " ").trim().take(max)

/**
 * Screen memory in Room (ADR-0035). Deleting a day or everything also deletes the matching summaries.
 * The database comes from a provider (perf report #3): constructing this store during Application
 * wiring must not build or open the database — the provider runs only when a query actually does.
 */
class RoomScreenNotes(
    private val db: () -> MemoryDatabase,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) : ScreenNotes {
    constructor(db: MemoryDatabase, zone: () -> ZoneId = { ZoneId.systemDefault() }) : this({ db }, zone)

    private val dao get() = db().dao()

    override fun append(c: VaultStore.Capture): Boolean =
        runCatching {
            val at = Instant.ofEpochMilli(c.atMillis).atZone(zone())
            val app = oneLine(c.app, MAX_LABEL)
            val title = oneLine(c.title, MAX_LABEL)
            dao.insertScreen(
                ScreenNoteRow(
                    day = at.toLocalDate(),
                    time = TIME.format(at),
                    atMillis = c.atMillis,
                    app = app,
                    title = title,
                    text = c.text,
                    appFolded = VaultStore.fold(app),
                    folded = FtsQuery.index("$app\n$title\n${c.text}"),
                ),
            )
        }.isSuccess

    override fun writable() = true

    override fun days(): List<LocalDate> = dao.screenDays()

    override fun read(date: LocalDate): List<VaultStore.Entry> = dao.screenDay(date).map { it.entry() }

    override fun search(
        query: String,
        app: String?,
        since: LocalDate?,
        until: LocalDate?,
        limit: Int,
    ): List<VaultStore.Entry> {
        val from = since ?: FIRST_DAY
        val to = until ?: LAST_DAY
        val n = limit.coerceAtLeast(1)
        val match = FtsQuery.build(query)
        val pattern = FtsQuery.like(app)
        val rows = if (match == null) dao.listScreen(pattern, from, to, n) else dao.searchScreen(match, pattern, from, to, n)
        return rows.map { it.entry() }
    }

    override fun prune(
        keepDays: Int,
        today: LocalDate,
    ): Int = if (keepDays <= 0) 0 else dao.pruneScreen(today.minusDays(keepDays.toLong()))

    override fun deleteDay(date: LocalDate): Boolean =
        db().runInTransaction<Boolean> {
            val screens = dao.deleteScreenDay(date)
            val digests = dao.deleteDigest(date)
            screens + digests > 0
        }

    override fun deleteAll(): Int =
        db().runInTransaction<Int> {
            dao.deleteAllDigests()
            dao.deleteAllScreen()
        }

    private fun ScreenNoteRow.entry() = VaultStore.Entry(day, time, app, title, text)

    private companion object {
        const val MAX_LABEL = 80
    }
}

/** Notification history in Room (ADR-0035). The caller has already applied the "never stored" rules. */
class RoomNotificationHistory(
    private val db: () -> MemoryDatabase,
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
) : NotificationHistory {
    constructor(db: MemoryDatabase, zone: () -> ZoneId = { ZoneId.systemDefault() }) : this({ db }, zone)

    override fun append(
        e: NotificationEntry,
        label: String,
    ): Boolean =
        runCatching {
            db().dao().insertNotification(
                NotificationRow(
                    postTime = e.postTime,
                    day = Instant.ofEpochMilli(e.postTime).atZone(zone()).toLocalDate(),
                    pkg = e.packageName,
                    app = oneLine(label, MAX_LABEL),
                    title = oneLine(e.title, MAX_TITLE),
                    text = oneLine(e.text, MAX_TEXT),
                ),
            )
        }.isSuccess

    override fun recent(
        now: Instant,
        hours: Long,
    ): List<NotificationEntry> =
        db().dao().notificationsBetween(now.minusSeconds(hours * 3600).toEpochMilli(), now.toEpochMilli()).map {
            NotificationEntry(key = "restored:${it.id}", packageName = it.pkg, title = it.title, text = it.text, postTime = it.postTime)
        }

    override fun prune(
        keepDays: Int,
        today: LocalDate,
    ): Int = if (keepDays <= 0) 0 else db().dao().pruneNotifications(today.minusDays(keepDays.toLong()))

    private companion object {
        const val MAX_LABEL = 80
        const val MAX_TITLE = 150
        const val MAX_TEXT = 300
    }
}

/** Daily summaries in Room (ADR-0035), searchable by memory_search. */
class RoomDigestStore(
    private val db: () -> MemoryDatabase,
    private val now: () -> Long = System::currentTimeMillis,
) : DigestStore {
    constructor(db: MemoryDatabase, now: () -> Long = System::currentTimeMillis) : this({ db }, now)

    override fun has(date: LocalDate) = db().dao().digest(date) != null

    override fun read(date: LocalDate): String? = db().dao().digest(date)?.note

    override fun write(
        date: LocalDate,
        note: String,
    ) = db().dao().upsertDigest(DigestRow(date, note, FtsQuery.index(note), now()))

    override fun latest(): Digest? = db().dao().latestDigest()?.let { Digest(it.day, it.note) }

    override fun search(
        query: String,
        since: LocalDate?,
        until: LocalDate?,
        limit: Int,
    ): List<Digest> {
        val match = FtsQuery.build(query) ?: return emptyList()
        val rows = db().dao().searchDigests(match, since ?: FIRST_DAY, until ?: LAST_DAY, limit.coerceAtLeast(1))
        return rows.map { Digest(it.day, it.note) }
    }

    override fun all(): List<Digest> = db().dao().allDigests().map { Digest(it.day, it.note) }
}
