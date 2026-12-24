package dev.clavent.memory.db

import dev.clavent.memory.VaultStore

/**
 * Builds the FTS4 MATCH text for a search (ADR-0035): every word folded (Turkish letters to ASCII, lower case) and
 * matched as a prefix. Only letters and digits survive, so a query cannot use FTS operators (operators are upper case;
 * folded words never are).
 */
object FtsQuery {
    private const val MAX_TERMS = 12
    private val SPLIT = Regex("[^\\p{L}\\p{N}]+")
    private val SPACE = Regex("\\s+")

    /** One word written with hyphens ("wi-fi", "e-posta"): indexed joined as well. */
    private val HYPHENATED = Regex("[\\p{L}\\p{N}]+(?:[-\\u2010\\u2011][\\p{L}\\p{N}]+)+")

    fun build(query: String): String? {
        val terms = VaultStore.fold(query).split(SPLIT).filter { it.isNotEmpty() }.take(MAX_TERMS)
        return if (terms.isEmpty()) null else terms.joinToString(" ") { "$it*" }
    }

    /**
     * Text for the FTS column: folded and split exactly like [build] splits a query. FTS4's simple tokenizer keeps
     * non-ASCII punctuation (’ — · NBSP) inside words, so it is replaced with spaces here first.
     */
    fun index(text: String): String =
        VaultStore.fold(text).split(SPACE).filter { it.isNotEmpty() }.flatMap { word ->
            val parts = word.split(SPLIT).filter { it.isNotEmpty() }
            // "Wi-Fi" is also indexed as "wifi", so a query typed without the hyphen finds it (2026-11-25 phone run).
            if (HYPHENATED.matches(word)) parts + parts.joinToString("") else parts
        }.joinToString(" ")

    /** `LIKE` pattern (escape `\`) for "contains", folded; null or blank matches everything. */
    fun like(part: String?): String {
        val folded = part?.let(VaultStore::fold)?.trim().orEmpty()
        val escaped = folded.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_")
        return "%$escaped%"
    }
}
