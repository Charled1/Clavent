package dev.clavent.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class BudgetSuggestionTest {
    private fun inputs(
        day: Int,
        budget: BudgetSignal?,
    ) = RuleInputs(
        LocalDateTime.of(2026, 11, day, 12, 0), emptyList(), false, false, 1,
        SuggestionRules.MESSAGING_PACKAGES, SuggestionRules.DIALER_PACKAGES, ZoneId.of("Europe/Istanbul"), budget = budget,
    )

    private fun budgetCards(
        day: Int,
        b: BudgetSignal?,
    ) = SuggestionRules.evaluate(
        inputs(day, b),
    ).filter { it.kind == SuggestionKind.BUDGET_REVIEW || it.kind == SuggestionKind.BUDGET_INCOME }

    @Test fun review_card_first_three_days() {
        val b = BudgetSignal(lastMonthExists = true, incomeKnown = true, entriesThisMonth = 0)
        assertEquals(listOf("budget-review:2026-10"), budgetCards(2, b).map { it.id })
        assertTrue(budgetCards(4, b).isEmpty())
        assertTrue(budgetCards(2, b.copy(lastMonthExists = false)).isEmpty())
    }

    @Test fun income_card_when_unknown_with_entries() {
        val cards = budgetCards(14, BudgetSignal(lastMonthExists = false, incomeKnown = false, entriesThisMonth = 2))
        assertEquals(listOf("budget-income:2026-11"), cards.map { it.id })
        assertEquals(SuggestionKind.BUDGET_INCOME, cards.single().kind)
    }

    @Test fun no_income_card_without_entries() {
        assertTrue(budgetCards(14, BudgetSignal(lastMonthExists = false, incomeKnown = false, entriesThisMonth = 0)).isEmpty())
        assertTrue(budgetCards(14, null).isEmpty())
    }

    @Test fun budget_kinds_are_learned() {
        assertEquals(
            "BUDGET_REVIEW",
            SuggestionLearning.typeOf(Suggestion.Rule("budget-review:2026-10", SuggestionKind.BUDGET_REVIEW, "Ekim")),
        )
        assertEquals(
            "BUDGET_INCOME",
            SuggestionLearning.typeOf(Suggestion.Rule("budget-income:2026-11", SuggestionKind.BUDGET_INCOME, null)),
        )
    }
}
