package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** User decisions 2026-12-06: one main balance; income adds, spending and investing take away; goals fill from what is left. */
class MainMoneyTest {
    private fun d(
        kind: Kind,
        amount: Long,
        day: Int,
    ) = MainMoney.Dated(kind, amount, LocalDate.of(2026, 12, day))

    // User 2026-12-06: income (with what last month carried over) minus spending; never typed in by hand.
    @Test
    fun `the balance is last month's carry plus this month's income minus spending and investing`() {
        val carried = listOf(MainMoney.Total(Kind.INCOME, 60_000), MainMoney.Total(Kind.FIXED, 20_000), MainMoney.Total(Kind.INVEST, 5_000))
        val month = listOf(d(Kind.INCOME, 45_000, 1), d(Kind.VARIABLE, 1_200, 2), d(Kind.FIXED, 15_000, 3), d(Kind.INVEST, 5_000, 4))
        val s = MainMoney.split(carried, month)
        assertEquals(35_000, s.carried)
        assertEquals(45_000, s.income)
        assertEquals(21_200, s.out)
        assertEquals(58_800, s.balance)
    }

    @Test
    fun `a saving record stays inside the main balance`() {
        assertEquals(10_000, MainMoney.split(emptyList(), listOf(d(Kind.INCOME, 10_000, 1), d(Kind.SAVING, 3_000, 2))).balance)
    }

    @Test
    fun `a minus carry is carried too`() {
        assertEquals(-2_000, MainMoney.split(listOf(MainMoney.Total(Kind.VARIABLE, 2_000)), emptyList()).balance)
    }

    @Test
    fun `monthly pace is the average net of the last three full months`() {
        val nets = mapOf(YearMonth.of(2026, 9) to 3_000L, YearMonth.of(2026, 10) to 5_000L, YearMonth.of(2026, 11) to 4_300L, YearMonth.of(2026, 12) to -9_000L)
        assertEquals(4_100, MainMoney.pace(nets, YearMonth.of(2026, 12)))
        assertEquals(0, MainMoney.pace(emptyMap(), YearMonth.of(2026, 12)))
    }

    @Test
    fun `a month's net uses the same signs`() {
        val e = listOf(MainMoney.Dated(Kind.INCOME, 40_000, LocalDate.of(2026, 11, 1)), MainMoney.Dated(Kind.VARIABLE, 30_000, LocalDate.of(2026, 11, 9)))
        assertEquals(mapOf(YearMonth.of(2026, 11) to 10_000L), MainMoney.monthlyNets(e))
    }

    @Test
    fun `no records means nothing known`() {
        assertNull(MainMoney.splitOrNull(emptyList(), emptyList()))
        assertEquals(0L, MainMoney.splitOrNull(listOf(MainMoney.Total(Kind.INCOME, 0)), emptyList())?.balance)
    }
}
