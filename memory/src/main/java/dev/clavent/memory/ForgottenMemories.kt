package dev.clavent.memory

import dev.clavent.settings.ProviderSecrets
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * What the user asked to forget or declined, so the automatic side does not learn it again from the next chat. Only
 * short one-way marks of the words are kept (in the same encrypted store as the memories), never the sentence, and
 * they expire. The user's own save of the same thing clears them.
 */
internal class ForgottenMemories(
    private val secrets: ProviderSecrets,
    private val now: () -> Long,
) {
    @Serializable
    private data class Entry(val marks: Set<String>, val at: Long)

    private val json = Json { ignoreUnknownKeys = true }

    fun add(texts: Collection<String>) {
        val current = load() ?: return
        val fresh = texts.map { Entry(marks(it), now()) }.filter { it.marks.isNotEmpty() }
        val others = current.filterNot { old -> fresh.any { it.marks == old.marks } }
        if (fresh.isNotEmpty()) store((fresh + others).take(MAX_ENTRIES))
    }

    fun contains(text: String): Boolean {
        val mine = marks(text)
        return load().orEmpty().any { matches(it.marks, mine) }
    }

    /** One encrypted-store read per result page. Match an embedded record even inside a longer document. */
    fun derivedFilter(): (String) -> Boolean {
        val entries = load() ?: return { true }
        if (entries.isEmpty()) return { false }
        return { text ->
            val tokens = marks(text)
            entries.any { it.marks.isNotEmpty() && tokens.containsAll(it.marks) }
        }
    }

    fun remove(text: String) {
        val current = load().orEmpty()
        val mine = marks(text)
        val kept = current.filterNot { matches(it.marks, mine) }
        if (kept.size != current.size) store(kept)
    }

    fun clear() = secrets.put(KEY, null)

    private fun store(entries: List<Entry>) = secrets.put(KEY, if (entries.isEmpty()) null else json.encodeToString(entries))

    /** Null: the value exists but cannot be read, so it must not be overwritten. */
    private fun load(): List<Entry>? {
        if (!secrets.has(KEY)) return emptyList()
        val raw = secrets.get(KEY).orEmpty()
        val entries = runCatching { json.decodeFromString<List<Entry>>(raw) }.getOrNull()
        return entries?.filter { now() - it.at <= UserMemoryStore.FORGOTTEN_FOR_MS }
    }

    private fun matches(
        left: Set<String>,
        right: Set<String>,
    ): Boolean {
        val union = left.union(right).size
        val sameNumbers = numbers(left) == numbers(right)
        return union > 0 && sameNumbers && left.intersect(right).size.toDouble() / union >= SAME
    }

    private fun numbers(marks: Set<String>): Set<String> = marks.filter { it.startsWith(NUMBER) }.toSet()

    private fun marks(text: String): Set<String> =
        contentTokens(text).map { token ->
            val number = token.any(Char::isDigit)
            (if (number) NUMBER else "") + hash(if (number) token else token.take(STEM_CHARS))
        }.toSet()

    private fun hash(token: String): String =
        MessageDigest.getInstance("SHA-256").digest(token.toByteArray()).take(HASH_BYTES)
            .joinToString("") { "%02x".format(it) }

    companion object {
        const val KEY = "forgotten_user_memories_v1"
        private const val MAX_ENTRIES = 100
        private const val SAME = 0.6
        private const val STEM_CHARS = 5
        private const val HASH_BYTES = 4
        private const val NUMBER = "#"
    }
}
