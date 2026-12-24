package dev.clavent.chat

import dev.clavent.diag.DiagLog
import dev.clavent.engine.FailoverReason
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Recent backup failovers in a small JSON file, like UsageStore: what the Model services screen
 * shows (Stitch 32) and nothing more. Route keys and the reason kind only — never error text or
 * content. Kept for seven days, newest twenty; a broken file is moved aside as .bak (PLAN §14 Y2).
 */
class FailoverHistoryStore(
    private val file: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    data class Event(
        val at: Long,
        val fromLabel: String,
        val toLabel: String,
        val reason: FailoverReason,
    )

    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

    private fun load(): List<Event> {
        if (!file.exists()) return emptyList()
        return runCatching { json.decodeFromString<List<Event>>(file.readText()) }.getOrElse {
            runCatching { file.renameTo(File(file.parentFile, file.name + ".bak")) }
            DiagLog.error("failover-history", "${file.name} unreadable; kept as ${file.name}.bak", it)
            emptyList()
        }
    }

    private fun prune(events: List<Event>): List<Event> =
        events.filter { it.at >= now() - KEEP_MS }.takeLast(MAX_EVENTS)

    @Synchronized
    fun record(event: Event) {
        val pruned = prune(load() + event)
        file.parentFile?.mkdirs()
        // Like UsageStore: write to a sibling tmp and move it over the live file atomically, so a
        // crash mid-write cannot tear the history into the .bak recovery path.
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(pruned))
        try {
            Files.move(
                tmp.toPath(),
                file.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    /** The newest [limit] events, newest first; events past the keep window never show. */
    @Synchronized
    fun recent(limit: Int): List<Event> =
        prune(load()).sortedByDescending { it.at }.take(limit.coerceAtLeast(0))

    companion object {
        private const val KEEP_MS = 7L * 24 * 3_600_000
        private const val MAX_EVENTS = 20
    }
}
