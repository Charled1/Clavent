package dev.clavent.budget

import dev.clavent.budget.Money.lira
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** Spec 2026-12-06 "tek havuz": every daily number comes from the main balance. */
class BudgetPoolTest {
    private val dec = YearMonth.of(2026, 12)
    private val today = LocalDate.of(2026, 12, 6)

    private fun e(
        day: Int,
        amount: Long,
        kind: Kind = Kind.VARIABLE,
        cat: String = "Market",
        note: String = "",
    ) = Entry(dec.atDay(day), amount, kind, cat, note, "")

    private fun fixed(
        amount: Long,
        last: YearMonth? = null,
        active: Boolean = true,
        end: YearMonth? = null,
        start: YearMonth = YearMonth.of(2026, 1),
    ) = Recurring(category = "Konut", kind = Kind.FIXED, amount = amount, note = "", day = 10, start = start, end = end, active = active, lastPosted = last)

    private val carried = listOf(MainMoney.Total(Kind.INCOME, lira(10_000)))
    private val month =
        listOf(
            e(1, lira(80_000), Kind.INCOME, "Gelir"),
            e(2, lira(40_673), Kind.VARIABLE),
            e(6, lira(380), Kind.VARIABLE),
        )
    private val rent = fixed(lira(12_000))
    private val bills = fixed(lira(3_000))

    private fun pool(
        entries: List<Entry> = month,
        recurring: List<Recurring> = listOf(rent, bills),
        share: Long = lira(5_000),
        on: LocalDate = today,
        ym: YearMonth = dec,
        before: List<MainMoney.Total> = carried,
    ) = BudgetPool.compute(ym, before, entries, recurring, share, on)

    @Test fun `december example`() {
        val p = pool()
        assertEquals(lira(10_000), p.carried)
        assertEquals(lira(48_947), p.balance)
        assertEquals(lira(15_000), p.fixedLeft)
        assertEquals(2, p.fixedLeftCount)
        assertEquals(lira(5_000), p.reserved)
        assertEquals(26, p.daysLeft)
        assertEquals(lira(380), p.todaySpent)
        assertEquals(lira(28_947) + lira(380), p.spendable)
        assertEquals((lira(28_947) + lira(380)) / 26, p.limit)
        assertEquals(p.limit - lira(380), p.todayLeft)
        assertTrue(p.known)
    }

    @Test fun `the bar parts add up to the balance`() {
        val p = pool()
        assertEquals(lira(28_947), p.freeNow)
        assertEquals(p.balance, p.freeNow + p.fixedLeft + p.reserved)
        // Spending today beyond what was free never shows a negative part.
        assertEquals(0L, pool(month + e(6, lira(40_000))).freeNow)
    }

    @Test fun `no income still gives a daily number from the balance`() {
        val p = pool(entries = listOf(e(2, lira(1_053))), recurring = emptyList(), share = 0, before = listOf(MainMoney.Total(Kind.INCOME, lira(50_000))))
        assertEquals(lira(48_947), p.balance)
        assertTrue(p.limit > 0)
        assertTrue(p.known)
    }

    @Test fun `a posted fixed cost leaves the remaining list`() {
        val p = pool(recurring = listOf(fixed(lira(12_000), last = dec)))
        assertEquals(0L, p.fixedLeft)
        assertEquals(0, p.fixedLeftCount)
    }

    @Test fun `inactive ended future or income recurring do not count`() {
        val p =
            pool(
                recurring =
                    listOf(
                        fixed(lira(1), active = false),
                        fixed(lira(2), end = YearMonth.of(2026, 11)),
                        fixed(lira(4), start = YearMonth.of(2027, 1)),
                        fixed(lira(8)).copy(kind = Kind.INCOME),
                    ),
            )
        assertEquals(0L, p.fixedLeft)
    }

    @Test fun `moved saving is not reserved again`() {
        val moved = e(5, lira(5_000), Kind.INVEST, "Birikim", "Vadeli")
        val p = pool(entries = month + moved)
        assertEquals(lira(5_000), p.savingMoved)
        assertEquals(0L, p.reserved)
        assertEquals(lira(43_947), p.balance)
        assertEquals(pool().spendable, p.spendable)
    }

    @Test fun `an ordinary investment is not a saving move`() {
        val p = pool(entries = month + e(5, lira(2_000), Kind.INVEST, "Yatırım"))
        assertEquals(0L, p.savingMoved)
        assertEquals(lira(5_000), p.reserved)
    }

    @Test fun `moving more than the share reserves nothing`() {
        val p = pool(entries = month + e(5, lira(5_000), Kind.INVEST, "birikim"), share = lira(2_000))
        assertEquals(0L, p.reserved)
    }

    @Test fun `not enough money floors spendable at zero and shows the gap`() {
        val p = pool(entries = listOf(e(2, lira(1_000))), before = listOf(MainMoney.Total(Kind.INCOME, lira(18_000))))
        // 17.000 − 15.000 − 5.000 = −3.000
        assertEquals(0L, p.spendable)
        assertEquals(lira(3_000), p.shortfall)
        assertEquals(0L, p.limit)
    }

    @Test fun spendingTodayCanCreateAShortfallWithoutChangingTheDailyLimit() {
        val p = pool(entries = listOf(e(6, lira(2000))), before = listOf(MainMoney.Total(Kind.INCOME, lira(21000))))
        assertEquals(lira(1000), p.shortfall)
        assertEquals(lira(1000) / 26, p.limit)
    }

    @Test fun `spending today lowers today left not the daily limit`() {
        val without = pool(entries = month.dropLast(1))
        val with = pool()
        assertEquals(without.limit, with.limit)
        assertEquals(with.limit - lira(380), with.todayLeft)
    }

    @Test fun `overspending today is flagged`() {
        val p = pool(entries = month + e(6, lira(5_000)))
        assertTrue(p.todayLeft < 0)
        assertTrue(p.overspent)
    }

    @Test fun `last day of month divides by one`() {
        val p = pool(on = LocalDate.of(2026, 12, 31))
        assertEquals(1, p.daysLeft)
        assertEquals(p.spendable, p.limit)
    }

    @Test fun `a past month shows its final state without a day`() {
        val nov = YearMonth.of(2026, 11)
        val p = pool(ym = nov, entries = listOf(Entry(nov.atDay(3), lira(500), Kind.VARIABLE, "Market", "", "")), before = emptyList())
        assertEquals(0, p.daysLeft)
        assertEquals(0L, p.fixedLeft)
        assertEquals(0L, p.reserved)
        assertEquals(0L, p.limit)
        assertFalse(p.overspent)
        assertEquals(-lira(500), p.balance)
    }

    @Test fun `entries of other months are ignored`() {
        val p = pool(entries = month + Entry(LocalDate.of(2027, 1, 2), lira(99_999), Kind.INCOME, "Gelir", "", ""))
        assertEquals(lira(48_947), p.balance)
    }

    @Test fun `nothing recorded is unknown`() {
        assertFalse(pool(entries = emptyList(), before = emptyList(), recurring = emptyList(), share = 0).known)
    }

    @Test fun `kurus survive the whole calculation`() {
        val p = pool(entries = listOf(e(1, 100_050, Kind.INCOME, "Gelir")), before = emptyList(), recurring = emptyList(), share = 0)
        assertEquals(100_050L, p.balance)
    }
}
