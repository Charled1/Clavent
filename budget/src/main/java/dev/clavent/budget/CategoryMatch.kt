package dev.clavent.budget

import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.db.CategoryRow

/**
 * "market", "MARKET " and "Market" are one category: matched by folded name, active categories first. A Turkish case
 * ending ("Markete", "Marketten": at most [MAX_SUFFIX] letters after the name) also matches; the longest name wins.
 */
object CategoryMatch {
    private const val MAX_SUFFIX = 3

    fun find(
        name: String,
        categories: List<CategoryRow>,
    ): CategoryRow? {
        val key = SuggestionRules.fold(name.trim())
        if (key.isEmpty()) return null
        val ordered = categories.sortedBy { it.archived }.map { it to SuggestionRules.fold(it.name.trim()) }
        ordered.firstOrNull { it.second == key }?.let { return it.first }
        return ordered
            .filter { (_, folded) -> folded.isNotEmpty() && key.startsWith(folded) && key.length - folded.length <= MAX_SUFFIX }
            .maxByOrNull { (_, folded) -> folded.length }
            ?.first
    }
}
