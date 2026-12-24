package dev.clavent.tools.notify

import android.app.Notification
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

// NotificationEntry lives in :mcp (same package, G2/A1).

/** In-memory ring buffer (Room in a later phase; ADR-0005: write first, process later). */
class NotificationStore(private val capacity: Int = 200) {
    private val entries = ArrayDeque<NotificationEntry>()

    /** Direct-reply actions by notification key (only while the notification is still posted). */
    val replyActions = ConcurrentHashMap<String, Notification.Action>()

    private val _posted =
        MutableSharedFlow<NotificationEntry>(extraBufferCapacity = 64, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val posted: SharedFlow<NotificationEntry> = _posted

    private val dropped = AtomicInteger(0)

    /** Keys of notifications still in the shade (seen posted, not yet removed); restored entries are never in it. */
    private val postedKeys = ConcurrentHashMap.newKeySet<String>()

    /** The notification was swiped away, opened or cancelled by its app. */
    fun markRemoved(key: String) {
        postedKeys.remove(key)
    }

    /** Whether [key] was posted in this process and has not been removed since. */
    fun isPosted(key: String): Boolean = key in postedKeys

    @Synchronized
    fun add(
        entry: NotificationEntry,
        /** False for Clavent's own notifications: readable, but no task trigger may react to them (no loops). */
        emit: Boolean = true,
    ): Boolean {
        postedKeys.add(entry.key)
        if (entries.any { it.key == entry.key && it.postTime == entry.postTime && it.text == entry.text }) return false
        entries.addLast(entry)
        while (entries.size > capacity) entries.removeFirst()
        if (emit && !_posted.tryEmit(entry)) {
            val count = dropped.incrementAndGet()
            DiagLog.log("notif", "posted buffer full, dropped=$count")
        }
        return true
    }

    /** Adds notifications read back from the vault, oldest first, without emitting them (no automation reruns). */
    @Synchronized
    fun restore(restored: List<NotificationEntry>) {
        fun same(
            a: NotificationEntry,
            b: NotificationEntry,
        ) = a.packageName == b.packageName && a.postTime / 60_000 == b.postTime / 60_000 && a.title == b.title
        // The same notification can be in the vault more than once (older builds logged it at every restart).
        restored.distinctBy { Triple(it.packageName, it.postTime / 60_000, it.title) }
            .filter { r -> entries.none { same(it, r) } }
            .forEach { entries.addFirst(it) }
        val sorted = entries.sortedBy { it.postTime }
        entries.clear()
        entries.addAll(sorted.takeLast(capacity))
    }

    @Synchronized
    fun recent(
        limit: Int,
        packageName: String? = null,
    ): List<NotificationEntry> =
        entries.asReversed()
            .asSequence()
            .filter { packageName == null || it.packageName == packageName }
            .take(limit)
            .toList()

    /** Notifications whose title or text contains [query] (case and Turkish letters ignored), newest first (notif_search). */
    @Synchronized
    fun search(
        query: String,
        packageName: String?,
        sinceMs: Long,
        limit: Int,
    ): List<NotificationEntry> {
        val q = dev.clavent.tools.screen.TextFinder.fold(query)
        return entries.asReversed()
            .asSequence()
            .filter { it.postTime >= sinceMs && (packageName == null || it.packageName == packageName) }
            .filter { q.isEmpty() || dev.clavent.tools.screen.TextFinder.fold(it.title + " " + it.text).contains(q) }
            .take(limit)
            .toList()
    }

    @Synchronized
    fun byKey(key: String): NotificationEntry? = entries.lastOrNull { it.key == key }

    companion object {
        val shared = NotificationStore()
    }
}
