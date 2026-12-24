package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** The daily number moved to the pool ([BudgetPoolTest]); what stays here is the category split. */
class BudgetMathTest {
    private val nov = YearMonth.of(2026, 11)

    private fun e(
        day: Int,
        amount: Long,
        kind: Kind = Kind.VARIABLE,
        cat: String = "Market",
    ) = Entry(LocalDate.of(2026, 11, day), amount, kind, cat, "", "")

    @Test fun categories_sorted() {
        val m = Month(nov, emptyList(), listOf(e(3, 100, cat = "Yemek"), e(4, 500), e(5, 50, cat = "Yemek"), e(6, 9000, Kind.FIXED, "Kira")), 0)
        assertEquals(listOf("Market" to 500L, "Yemek" to 150L), BudgetMath.categories(m))
    }
}
