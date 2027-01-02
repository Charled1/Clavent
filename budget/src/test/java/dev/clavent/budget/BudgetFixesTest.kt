package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** One test for each budget error found by running the code on 2026-12-30. */
class BudgetFixesTest {
    private fun d(s: String) = LocalDate.parse(s)

    private fun lira(l: Long) = l * 100

    private fun e(
        day: String,
        amount: Long,
        kind: Kind = Kind.VARIABLE,
        category: String = "Market",
        source: EntrySource = EntrySource.MANUAL,
    ) = Entry(d(day), lira(amount), kind, category, "", "", source = source)

    private fun pool(
        entries: List<Entry>,
        today: String,
        recurring: List<Recurring> = emptyList(),
        carried: Long = 0,
    ) = BudgetPool.compute(
        YearMonth.from(d(today)),
        if (carried == 0L) emptyList() else listOf(MainMoney.Total(Kind.INCOME, lira(carried))),
        entries,
        recurring,
        0,
        d(today),
    )

    private val rent = Recurring(1, "Kira", Kind.FIXED, lira(15_000), "", 25, YearMonth.of(2026, 1), lastPosted = YearMonth.of(2026, 10))

    @Test fun `pay written for a later day cannot be spent yet`() {
        val now = e("2026-12-01", 10_000, Kind.INCOME, "Devir")
        val later = e("2026-12-28", 45_000, Kind.INCOME, "Maaş")
        assertEquals(lira(10_000), pool(listOf(now, later), "2026-12-10").balance)
        assertEquals(lira(55_000), pool(listOf(now, later), "2026-12-28").balance)
        // Spending written ahead is promised already.
        assertEquals(lira(9_000), pool(listOf(now, e("2026-12-20", 1_000)), "2026-12-10").balance)
    }

    @Test fun `an unpaid rent is still owed when the month turns`() {
        assertEquals(lira(15_000), pool(listOf(e("2026-11-02", 30_000, Kind.INCOME, "Maaş")), "2026-11-30", listOf(rent)).fixedLeft)
        // November's and December's.
        assertEquals(lira(30_000), pool(emptyList(), "2026-12-01", listOf(rent), carried = 30_000).fixedLeft)
        assertEquals(lira(15_000), pool(emptyList(), "2026-12-01", listOf(rent.copy(lastPosted = YearMonth.of(2026, 11))), carried = 30_000).fixedLeft)
    }

    @Test fun `one large sale does not hide the pay`() {
        val pays = (8..12).map { e("2026-%02d-15".format(it), 45_000, Kind.INCOME, "Maaş") }
        val sale = e("2026-11-20", 100_000, Kind.INCOME, "Araba satışı")
        val today = d("2026-12-16")
        assertEquals(Paydays.find(pays, today), Paydays.find(pays + sale, today))
        assertEquals(Paydays.cycle(15, pays, today), Paydays.cycle(15, pays + sale, today))
    }

    @Test fun `a small payment in between does not settle the card bill`() {
        val bills = listOf(e("2026-10-20", 8_000, category = "Kart ödemesi"), e("2026-11-20", 8_000, category = "Kart ödemesi"))
        val cycle = Cycle(d("2026-12-01"), d("2027-01-01"))
        val part = Dues.card(bills + e("2026-12-04", 500, category = "Kart ödemesi"), emptyList(), d("2026-12-05"), cycle)
        assertEquals(Due(d("2026-12-20"), "Kart ödemesi", lira(7_500), guess = true), part)
        assertEquals(null, Dues.card(bills + e("2026-12-04", 7_900, category = "Kart ödemesi"), emptyList(), d("2026-12-05"), cycle))
    }

    @Test fun `a changed limit warns again`() {
        val month = Month(YearMonth.of(2026, 12), emptyList(), listOf(e("2026-12-05", 4_100)))
        val first = LimitAlerts.check(month, mapOf("Market" to lira(4_000)), emptySet())
        val more = month.copy(entries = month.entries + e("2026-12-20", 2_100))
        val second = LimitAlerts.check(more, mapOf("Market" to lira(6_000)), first.sent)
        assertEquals(listOf(100), second.alerts.map { it.threshold })
        assertEquals(emptyList<LimitAlerts.Alert>(), LimitAlerts.check(more, mapOf("Market" to lira(6_000)), second.sent).alerts)
        // Marks written before this version keep the month quiet.
        assertEquals(emptyList<LimitAlerts.Alert>(), LimitAlerts.check(month, mapOf("Market" to lira(4_000)), setOf("2026-12|market|80", "2026-12|market|100")).alerts)
    }

    @Test fun `money put into savings counts towards the pace`() {
        val moves =
            (9..11).flatMap {
                val m = YearMonth.of(2026, it)
                listOf(
                    MainMoney.Dated(Kind.INCOME, lira(40_000), m.atDay(1)),
                    MainMoney.Dated(Kind.VARIABLE, lira(30_000), m.atDay(10)),
                    MainMoney.Dated(Kind.INVEST, lira(10_000), m.atDay(11)),
                )
            }
        val pace = MainMoney.pace(MainMoney.monthlyNets(moves), YearMonth.of(2026, 12))
        assertEquals(lira(10_000), pace)
        val goal = SavingGoal(1, "Araba", "", lira(300_000), null, 1, null, 7, 0)
        val views = GoalMath.allocate(0, listOf(goal)) { lira(30_000) }.first
        assertNotNull(GoalMath.plan(views, pace, YearMonth.of(2026, 12)).single().eta)
    }

    @Test fun `one investment fills two goals only once`() {
        val a = SavingGoal(1, "Araba", "", lira(20_000), null, 1, null, 7, 0)
        val views = GoalMath.allocate(0, listOf(a, a.copy(id = 2, priority = 2))) { lira(30_000) }.first
        assertEquals(listOf(lira(20_000), lira(10_000)), views.map { it.saved })
        // Alone, a goal keeps showing the whole value.
        assertEquals(lira(30_000), GoalMath.allocate(0, listOf(a)) { lira(30_000) }.first.single().saved)
    }

    @Test fun `a repeating subscription is set aside and does not eat the day it is paid`() {
        val netflix = Recurring(1, "Netflix", Kind.VARIABLE, lira(300), "", 20, YearMonth.of(2026, 1), lastPosted = YearMonth.of(2026, 11))
        val start = e("2026-12-01", 10_000, Kind.INCOME, "Devir")
        assertEquals(lira(300), pool(listOf(start), "2026-12-10", listOf(netflix)).fixedLeft)
        val paid = pool(listOf(start, e("2026-12-20", 300, category = "Netflix", source = EntrySource.RECURRING)), "2026-12-20", listOf(netflix.copy(lastPosted = YearMonth.of(2026, 12))))
        assertEquals(0, paid.todaySpent)
        assertEquals(0, paid.fixedLeft)
    }

    @Test fun `the card bill paid today does not use up the day`() {
        val start = e("2026-12-01", 20_000, Kind.INCOME, "Devir")
        val day = pool(listOf(start, e("2026-12-20", 9_000, category = "Kredi kartı ödemesi"), e("2026-12-20", 200, category = "Market")), "2026-12-20")
        assertEquals(lira(200), day.todaySpent)
        assertEquals(lira(10_800), day.balance)
        assertEquals(lira(11_000) / 12, day.limit)
    }

    @Test fun `instalments that ended have no next date`() {
        val tv = Recurring(1, "Taksit", Kind.FIXED, lira(1_000), "TV", 5, YearMonth.of(2026, 7), YearMonth.of(2026, 12), lastPosted = YearMonth.of(2026, 11))
        assertEquals(LocalDate.of(2026, 12, 5), RecurringCatchUp.next(tv, LocalDate.of(2026, 12, 1)))
        assertNull(RecurringCatchUp.next(tv.copy(lastPosted = YearMonth.of(2026, 12)), LocalDate.of(2026, 12, 6)))
    }
}
