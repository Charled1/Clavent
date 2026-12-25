package dev.clavent.memory

import dev.clavent.checklist.Checklist
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

enum class SavedKind { MEMORY, LIST, SCREEN, SUMMARY }

/** One search result (D.15). [id]: the memory or list id; null for screens and summaries. */
data class SavedHit(
    val kind: SavedKind,
    val title: String,
    val snippet: String,
    val at: LocalDate?,
    val id: String?,
)

/**
 * "Kaydedilenlerde ara" (D.15): the user's own saves (memory, lists) first, then screen memory and daily summaries.
 * Matching is the screen memory's rule (ADR-0035 FtsQuery): every word, Turkish letters folded, at the start of a word.
 * Memory and lists are small encrypted stores searched in memory; screens and summaries use their FTS queries.
 */
object SavedSearch {
    private val SPLIT = Regex("""[^\p{L}\p{N}]+""")
    private const val SNIPPET = 200

    private fun words(s: String) = VaultStore.fold(s).split(SPLIT).filter { it.isNotEmpty() }

    /** Every word of [query] starts some word of [text]; a query without letters or digits matches nothing. */
    fun matches(
        query: String,
        text: String,
    ): Boolean {
        val q = words(query)
        if (q.isEmpty()) return false
        val t = words(text)
        return q.all { w -> t.any { it.startsWith(w) } }
    }

    fun search(
        query: String,
        memories: List<UserMemory>,
        lists: List<Checklist>,
        screens: (String, Int) -> List<VaultStore.Entry>,
        summaries: (String, Int) -> List<Digest>,
        limit: Int = 20,
        zone: ZoneId = ZoneId.systemDefault(),
    ): List<SavedHit> {
        if (words(query).isEmpty() || limit <= 0) return emptyList()

        fun date(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        val own =
            memories.filter { matches(query, it.text) }.sortedByDescending { it.updatedAt }.map {
                SavedHit(SavedKind.MEMORY, it.text.lineSequence().first().take(60), it.text.take(SNIPPET), date(it.updatedAt), it.id)
            } +
                lists.filter { matches(query, it.title + "\n" + it.content) }.sortedByDescending { it.updatedAt }.map { l ->
                    val lines = l.content.lines().filter { matches(query, it) }.ifEmpty { l.content.lines().take(3) }
                    SavedHit(SavedKind.LIST, l.title, lines.joinToString("\n").take(SNIPPET), date(l.updatedAt), l.id)
                }
        if (own.size >= limit) return own.take(limit)
        val seen =
            screens(query, limit - own.size).map { e ->
                SavedHit(SavedKind.SCREEN, listOf(e.app, e.title).filter { it.isNotBlank() }.joinToString(" · "), e.text.take(SNIPPET), e.date, null)
            }
        val soFar = own + seen
        if (soFar.size >= limit) return soFar.take(limit)
        return soFar + summaries(query, limit - soFar.size).map { SavedHit(SavedKind.SUMMARY, "", it.note.take(SNIPPET), it.date, null) }
    }
}
