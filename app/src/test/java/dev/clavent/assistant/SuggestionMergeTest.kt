package dev.clavent.assistant

import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestionMergeTest {
    private fun rule(id: String) = Suggestion.Rule(id, SuggestionKind.BILL, null)

    private fun claude(id: String) = Suggestion.Claude(id, "t", "a", "p")

    @Test fun rules_first_then_claude_max_three() {
        val out = mergeSuggestions(listOf(rule("r1"), rule("r2")), listOf(claude("c1"), claude("c2")), dismissed = { false })
        assertEquals(listOf("r1", "r2", "c1"), out.map { it.id })
    }

    @Test fun dedupes_by_id_and_skips_dismissed() {
        val out =
            mergeSuggestions(listOf(rule("r1"), rule("r1"), rule("r2")), listOf(claude("c1"), claude("c2")), dismissed = { it == "r2" })
        assertEquals(listOf("r1", "c1", "c2"), out.map { it.id })
    }
}
