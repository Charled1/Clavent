package dev.clavent.memory

import dev.clavent.settings.ProviderSecrets
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID

@Serializable
enum class MemoryKind(val wireName: String) {
    FACT("fact"),
    PREFERENCE("preference"),
    ;

    companion object {
        fun parse(value: String): MemoryKind? = entries.firstOrNull { it.wireName.equals(value.trim(), ignoreCase = true) }
    }
}

@Serializable
enum class MemoryProvenance { USER, MODEL }

@Serializable
data class MemoryChange(val at: Long, val author: MemoryProvenance, val source: String, val reason: String)

@Serializable
data class UserMemory(
    val id: String,
    val kind: MemoryKind,
    val text: String,
    val createdAt: Long,
    val updatedAt: Long,
    val provenance: MemoryProvenance = MemoryProvenance.USER,
    /** Last auto-recall attachment (0 = never recalled); drives the 90-day stale flag. */
    val lastRecalledAt: Long = 0,
    /** Learned-from origin: "" (chat/manual) or "task:<id>" for a background task run. */
    val source: String = "",
    /** The text this record replaced when a newer statement contradicted it ("" = none); lets the user take it back. */
    val previous: String = "",
    /** Rides along with every message; null = decided by what it says ([ridesAlong]). */
    val always: Boolean? = null,
    /** From this moment it is no longer used (0 = never ends). */
    val expiresAt: Long = 0,
    val links: Set<String> = emptySet(),
    val changes: List<MemoryChange> = emptyList(),
)

enum class MemoryRejection {
    EMPTY,
    TOO_LONG,
    SECRET_LIKE,
    ITEM_LIMIT,
    TOTAL_LIMIT,
    UNKNOWN_ID,
    STALE_WRITE,
    UNREADABLE,
}

sealed interface MemorySaveResult {
    data class Saved(val memory: UserMemory, val created: Boolean) : MemorySaveResult

    data class Rejected(val reason: MemoryRejection) : MemorySaveResult
}

/**
 * Explicit user facts/preferences, encrypted by the app's Android Keystore-backed [ProviderSecrets]. This is separate
 * from ADR-0013 screen-history Markdown: there is no shared-storage copy, screen capture, or automatic ingestion.
 */
@Suppress("TooManyFunctions") // One encrypted value: every change to it must go through this one lock.
class UserMemoryStore(
    private val secrets: ProviderSecrets,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val forgotten = ForgottenMemories(secrets, now)

    @Synchronized
    fun all(): List<UserMemory> = load().orEmpty()

    @Synchronized
    fun save(
        kind: MemoryKind,
        text: String,
        existingId: String? = null,
        provenance: MemoryProvenance = MemoryProvenance.USER,
        expectedUpdatedAt: Long? = null,
    ): MemorySaveResult = write(kind, text, existingId, provenance, expectedUpdatedAt)

    /** Saves what the automatic side learned; with [target] it replaces that record and keeps its old text. */
    @Synchronized
    internal fun learn(
        candidate: MemoryCandidate,
        target: UserMemory? = null,
    ): MemorySaveResult =
        write(candidate.kind, candidate.text, target?.id, MemoryProvenance.MODEL, target?.updatedAt) { saved, old ->
            saved.copy(
                source = cleanMemorySource(candidate.source),
                previous = old?.text.orEmpty(),
                always = candidate.always ?: old?.always,
                expiresAt = candidate.expiresAt,
            )
        }

    /** Undoes the last replacement of [id]: the old text comes back and the newer one is not learned again. */
    @Synchronized
    fun revert(id: String): Boolean {
        val memory = load().orEmpty().firstOrNull { it.id == id && it.previous.isNotBlank() } ?: return false
        val result = write(memory.kind, memory.previous, id, MemoryProvenance.USER, memory.updatedAt)
        if (result is MemorySaveResult.Saved) forgotten.add(listOf(memory.text))
        return result is MemorySaveResult.Saved
    }

    private fun write(
        kind: MemoryKind,
        text: String,
        existingId: String?,
        provenance: MemoryProvenance,
        expectedUpdatedAt: Long?,
        shape: (saved: UserMemory, old: UserMemory?) -> UserMemory = { saved, _ -> saved },
    ): MemorySaveResult {
        val clean = text.trim()
        if (clean.isEmpty()) return MemorySaveResult.Rejected(MemoryRejection.EMPTY)
        if (clean.length > MAX_TEXT_CHARS) return MemorySaveResult.Rejected(MemoryRejection.TOO_LONG)
        if (MemoryContentPolicy.findSecret(clean) != null) return MemorySaveResult.Rejected(MemoryRejection.SECRET_LIKE)

        val current = load() ?: return MemorySaveResult.Rejected(MemoryRejection.UNREADABLE)
        val id = existingId?.trim()?.takeIf { it.isNotEmpty() }
        val old = id?.let { wanted -> current.firstOrNull { it.id == wanted } }
        if (id != null && old == null) return MemorySaveResult.Rejected(MemoryRejection.UNKNOWN_ID)
        if (expectedUpdatedAt != null && old?.updatedAt != expectedUpdatedAt) {
            return MemorySaveResult.Rejected(MemoryRejection.STALE_WRITE)
        }
        if (old == null && current.size >= MAX_ITEMS) return MemorySaveResult.Rejected(MemoryRejection.ITEM_LIMIT)

        val retained = current.filterNot { it.id == id }
        if (retained.sumOf { it.text.length } + clean.length > MAX_TOTAL_CHARS) {
            return MemorySaveResult.Rejected(MemoryRejection.TOTAL_LIMIT)
        }

        val timestamp = maxOf(now(), (current.maxOfOrNull(UserMemory::updatedAt) ?: 0L) + 1L)
        val unchanged = old?.takeIf { it.text == clean }
        val edited =
            shape(
                UserMemory(
                    id = old?.id ?: UUID.randomUUID().toString(),
                    kind = kind,
                    text = clean,
                    createdAt = old?.createdAt ?: timestamp,
                    updatedAt = timestamp,
                    provenance = provenance,
                    lastRecalledAt = old?.lastRecalledAt ?: 0,
                    source = old?.source.orEmpty(),
                    previous = unchanged?.previous.orEmpty(),
                    always = old?.always,
                    expiresAt = unchanged?.expiresAt ?: 0,
                    links = old?.links.orEmpty(),
                    changes = old?.changes.orEmpty(),
                ),
                old,
            )
        val memory =
            if (old == null || unchanged != null) {
                edited
            } else {
                val reason =
                    when {
                        provenance == MemoryProvenance.USER -> "user_edit"
                        old.kind == MemoryKind.PREFERENCE -> "preference_update"
                        else -> "fact_update"
                    }
                val change = MemoryChange(timestamp, provenance, old.source, reason)
                edited.copy(changes = (old.changes + change).takeLast(10))
            }
        val next = (retained + memory).sorted().take(MAX_ITEMS)
        secrets.put(KEY, json.encodeToString(next))
        forgotten.remove(clean)
        return MemorySaveResult.Saved(memory, created = old == null)
    }

    /** Exact IDs only. Recheck both snapshots after the approval dialog. No copied text. */
    @Synchronized
    fun connect(
        a: UserMemory,
        b: UserMemory,
        remove: Boolean,
    ): Boolean {
        if (a.id == b.id) return false
        val all = load() ?: return false
        if (a !in all || b !in all) return false
        val next =
            all.map { row ->
                val other =
                    when (row.id) {
                        a.id -> b.id
                        b.id -> a.id
                        else -> return@map row
                    }
                row.copy(links = if (remove) row.links - other else row.links + other)
            }
        if (next == all) return false
        secrets.put(KEY, json.encodeToString(next))
        return true
    }

    @Synchronized
    fun deleteIfUnchanged(snapshot: UserMemory): Boolean = snapshot in load().orEmpty() && delete(snapshot.id)

    /** Deletes one memory; it is not learned again on its own ([isForgotten]). */
    fun delete(id: String): Boolean = deleteAll(listOf(id)) > 0

    /** Deletes [ids] and returns how many existed. */
    @Synchronized
    fun deleteAll(ids: Collection<String>): Int {
        val (gone, next) = load().orEmpty().partition { it.id in ids }
        if (gone.isNotEmpty()) {
            val removed = gone.map { it.id }.toSet()
            val texts = gone.flatMap { listOf(it.text, it.previous) }.filter(String::isNotBlank).toSet()
            val kept = next.map { it.copy(links = it.links - removed, previous = if (it.previous in texts) "" else it.previous) }
            secrets.put(KEY, json.encodeToString(kept))
            forgotten.add(texts)
        }
        return gone.size
    }

    /** The user declined to keep [text]: the automatic side must not bring it up again. */
    @Synchronized
    fun decline(text: String) = forgotten.add(listOf(text))

    /** Whether the user forgot or declined something that says the same as [text]. */
    @Synchronized
    fun hiddenFromRecall(): (String) -> Boolean = forgotten.derivedFilter()

    @Synchronized
    fun isForgotten(text: String): Boolean = forgotten.contains(text)

    /**
     * Removes every explicit memory and returns how many were deleted. An unreadable stored value
     * is never overwritten (0), matching [delete]: the ciphertext stays until it can be read.
     */
    @Synchronized
    fun deleteAll(): Int {
        val current = load()
        val deleted =
            if (current == null || current.isEmpty()) {
                0
            } else {
                secrets.put(KEY, null)
                forgotten.clear()
                current.size
            }
        return deleted
    }

    /**
     * Stamps the learned-from origin of a just-saved record ("task:<id>" for task runs); the
     * plain [save] signature stays untouched, and edits through [save] keep the existing source.
     */
    @Synchronized
    fun setSource(
        id: String,
        source: String,
    ): Boolean {
        val clean = cleanMemorySource(source)
        return clean.isNotEmpty() && change(id) { it.copy(source = clean) }
    }

    /** Whether this memory goes with every message. */
    @Synchronized
    fun setAlways(
        id: String,
        always: Boolean,
    ): Boolean = change(id) { it.copy(always = always) }

    private fun change(
        id: String,
        edit: (UserMemory) -> UserMemory,
    ): Boolean {
        val current = load().orEmpty()
        val found = current.any { it.id == id }
        if (found) secrets.put(KEY, json.encodeToString(current.map { if (it.id == id) edit(it) else it }))
        return found
    }

    /**
     * Stamps [ids] as recalled now (auto-recall, öğrenen hafıza); text, kind and updatedAt stay put. The stamp only
     * drives a ninety-day flag, so one within the last hour is left alone instead of rewriting the store every message.
     */
    @Synchronized
    fun touchRecalled(ids: Collection<String>) {
        val wanted = ids.toSet()
        val current = if (wanted.isEmpty()) null else load()
        val stamp = now()
        val due = current.orEmpty().filter { it.lastRecalledAt == 0L || stamp - it.lastRecalledAt >= RECALL_STAMP_MS }
        if (current != null && due.any { it.id in wanted }) {
            secrets.put(
                KEY,
                json.encodeToString(
                    current.map { memory -> if (memory.id in wanted) memory.copy(lastRecalledAt = stamp) else memory },
                ),
            )
        }
    }

    /** Null means the encrypted value exists but cannot be read; callers must not overwrite it. */
    private fun load(): List<UserMemory>? {
        if (!secrets.has(KEY)) return emptyList()
        val raw = secrets.get(KEY) ?: return null
        val decoded =
            runCatching { json.decodeFromString<List<UserMemory>>(raw) }.getOrNull()
                ?: return null
        val accepted = ArrayList<UserMemory>()
        var totalChars = 0
        decoded.sorted().distinctBy(UserMemory::id).forEach { memory ->
            val readable =
                memory.id.isNotBlank() && memory.text.isNotBlank() &&
                    memory.text.length <= MAX_TEXT_CHARS && memory.source.length <= MAX_SOURCE_CHARS &&
                    MemoryContentPolicy.findSecret(memory.text) == null
            if (readable && accepted.size < MAX_ITEMS && totalChars + memory.text.length <= MAX_TOTAL_CHARS) {
                accepted += memory
                totalChars += memory.text.length
            }
        }
        return accepted
    }

    private fun List<UserMemory>.sorted() = sortedWith(compareByDescending(UserMemory::updatedAt).thenByDescending(UserMemory::createdAt).thenBy(UserMemory::id))

    companion object {
        const val KEY = "explicit_user_memories_v1"
        const val MAX_ITEMS = 100
        const val MAX_TEXT_CHARS = 2_000
        const val MAX_TOTAL_CHARS = 100_000
        const val MAX_SOURCE_CHARS = 128

        /** How long a forgotten memory stays blocked from being learned again on its own. */
        const val FORGOTTEN_FOR_MS = 180L * 24 * 60 * 60 * 1000
        private const val RECALL_STAMP_MS = 60 * 60 * 1000L
    }
}
