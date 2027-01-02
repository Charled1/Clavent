package dev.clavent.ui.home

import dev.clavent.R
import dev.clavent.budget.BudgetPool
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.budget.ui.MainMoneyLabels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class AreaChatCardTest {
    private val today = LocalDate.of(2026, 12, 22)

    private fun pool(vararg entries: Entry) = BudgetPool.compute(YearMonth.of(2026, 12), emptyList(), entries.toList(), emptyList(), 0, today)

    private fun entry(
        kind: Kind,
        amount: Long,
        day: Int,
    ) = Entry(LocalDate.of(2026, 12, day), amount, kind, "Diğer", "", "")

    private val words = { id: Int -> id.toString() }

    @Test fun `the money, today's part and what is left to the month's end`() {
        val card = budgetCard("Bütçe", pool(entry(Kind.INCOME, 1_000_000, 1), entry(Kind.VARIABLE, 100_000, 22)), 0, false, words)
        assertEquals(R.string.area_card_money.toString() to MainMoneyLabels.withUnit(900_000, false), card.big)
        assertEquals(listOf(R.string.area_card_today, R.string.area_card_to_month_end).map { it.toString() }, card.rows.map { it.first })
        // 10 days left, today included: 1,000.00 a day, and today's thousand is spent.
        assertEquals(MainMoneyLabels.withUnit(0, false), card.rows[0].second)
        assertEquals(MainMoneyLabels.withUnit(900_000, false), card.rows[1].second)
    }

    @Test fun `a day over its part says by how much`() {
        val card = budgetCard("Bütçe", pool(entry(Kind.INCOME, 1_000_000, 1), entry(Kind.VARIABLE, 150_000, 22)), 0, false, words)
        assertEquals(R.string.area_card_over.toString() to MainMoneyLabels.withUnit(50_000, false), card.rows[0])
    }

    @Test fun `hidden amounts stay hidden, and no record is no zero`() {
        val card = budgetCard("Bütçe", pool(entry(Kind.INCOME, 1_000_000, 1)), 0, true, words)
        assertTrue((card.rows.map { it.second } + card.big!!.second).all { MainMoneyLabels.MASK in it })
        assertNull(budgetCard("Bütçe", pool(), 0, false, words).big)
    }

    @Test fun `what is in the fund is not in the account`() {
        val card = budgetCard("Bütçe", pool(entry(Kind.INCOME, 1_000_000, 1)), 400_000, false, words)
        assertEquals(MainMoneyLabels.withUnit(600_000, false), card.big?.second)
        assertEquals(R.string.area_card_fund.toString() to MainMoneyLabels.withUnit(400_000, false), card.rows.last())
    }
}
