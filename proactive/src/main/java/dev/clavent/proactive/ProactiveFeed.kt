package dev.clavent.proactive

import dev.clavent.diag.DiagLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.SetSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File

/**
 * The Proactive feed (spec §5.1): `<dir>/feed.json` in app storage (outside proot), at most [MAX_CARDS] cards and
 * [MAX_AGE_DAYS] days. A dismissed card is kept (hidden) so the same id never comes back. Muted kinds live in `muted.json`.
 */
class ProactiveFeed(
    private val dir: File,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val feedFile = File(dir, "feed.json")
    private val mutedFile = File(dir, "muted.json")
    private var all: List<ProactiveCard> = load()
    private val _cards = MutableStateFlow(visible())

    /** Visible cards, newest first. */
    val cards: StateFlow<List<ProactiveCard>> = _cards

    @Synchronized
    fun has(id: String): Boolean = all.any { it.id == id }

    @Synchronized
    fun add(card: ProactiveCard): Boolean {
        if (card.route == Route.DROP || has(card.id)) return false
        save(listOf(card) + all)
        return true
    }

    @Synchronized
    internal fun recentlyNotified(
        kind: String,
        now: Long,
    ): Boolean = all.any { it.kind == kind && it.route == Route.NOTIFY && now - it.createdAt in 0L until 15 * 60_000L }

    @Synchronized
    internal fun deliveryFailed(id: String) =
        save(
            all.map {
                if (it.id == id) it.copy(route = Route.FEED, deliveryReason = "unavailable") else it
            },
        )

    @Synchronized
    fun dismiss(
        id: String,
        explicit: Boolean = false,
    ) = save(
        all.map {
            when {
                it.id != id || it.dismissed -> it
                explicit && it.kind == Kinds.CAMPAIGN -> it.copy(dismissed = true, campaignDismissedAt = clock(), passed = true)
                explicit -> it.copy(dismissed = true, passed = true)
                else -> it.copy(dismissed = true)
            }
        },
    )

    /** Only deliberate dismissals in the feed count, never housekeeping or muting. */
    @Synchronized
    internal fun campaignsPaused(now: Long): Boolean = all.count { card -> card.campaignDismissedAt?.let { now - it in 0L until DAY_MS } == true } >= 2

    /** The newest card of a kind the user passed over twice: time to ask once whether it should stop. Null = nothing to ask. */
    @Synchronized
    fun tired(): ProactiveCard? {
        val quiet = muted()
        return all.filter { it.passed && it.kind !in quiet }.groupBy { it.kind }.values.firstOrNull { it.size >= 2 }?.first()
    }

    /** The user keeps the kind; it is asked again only after two more are passed over. */
    @Synchronized
    fun keep(kind: String) = save(all.map { if (it.kind == kind && it.passed) it.copy(passed = false) else it })

    @Synchronized
    fun markAllSeen() {
        if (all.any { !it.seen }) save(all.map { it.copy(seen = true) })
    }

    @Synchronized
    fun unseenCount(): Int = all.count { !it.seen && !it.dismissed }

    @Synchronized
    fun muted(): Set<String> = runCatching { json.decodeFromString(SetSerializer(String.serializer()), mutedFile.readText()) }.getOrDefault(emptySet())

    @Synchronized
    fun mute(kind: String) = writeMuted(muted() + kind)

    @Synchronized
    fun unmute(kind: String) = writeMuted(muted() - kind)

    private fun writeMuted(set: Set<String>) = write(mutedFile, json.encodeToString(SetSerializer(String.serializer()), set))

    private fun visible() = all.filterNot { it.dismissed }

    private fun prune(list: List<ProactiveCard>): List<ProactiveCard> {
        val oldest = clock() - MAX_AGE_DAYS * DAY_MS
        return list.filter { it.createdAt >= oldest && it.kind !in RETIRED }.sortedByDescending { it.createdAt }.take(MAX_CARDS)
    }

    private fun load(): List<ProactiveCard> {
        if (!feedFile.exists()) return emptyList()
        return runCatching { prune(json.decodeFromString(ListSerializer(ProactiveCard.serializer()), feedFile.readText())) }
            .getOrElse {
                DiagLog.log(TAG, "feed unreadable, starting empty")
                feedFile.copyTo(File(dir, "feed.json.bak"), overwrite = true)
                emptyList()
            }
    }

    private fun save(list: List<ProactiveCard>) {
        all = prune(list)
        write(feedFile, json.encodeToString(ListSerializer(ProactiveCard.serializer()), all))
        _cards.value = visible()
    }

    private fun write(
        file: File,
        text: String,
    ) {
        dir.mkdirs()
        val tmp = File(dir, file.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            file.delete()
            tmp.renameTo(file)
        }
    }

    companion object {
        const val MAX_CARDS = 200
        const val MAX_AGE_DAYS = 14L

        /** The daily virtual-trading card: its number is on the ruler now (ADR-0100), stored ones go too. */
        private val RETIRED = setOf("paper_day")
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val TAG = "proactive"
    }
}
