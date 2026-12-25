package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

class BudgetCycleTest {
    private fun d(s: String) = LocalDate.parse(s)

    private fun lira(l: Long) = l * 100

    private fun e(
        day: String,
        amount: Long,
        kind: Kind = Kind.VARIABLE,
        category: String = "Market",
        note: String = "",
    ) = Entry(d(day), lira(amount), kind, category, note, "")

    private fun pay(
        day: String,
        amount: Long = 42_000,
    ) = e(day, amount, Kind.INCOME, "Maaş")

    private val rent = Recurring(1, "Kira", Kind.FIXED, lira(11_000), "", 25, YearMonth.of(2026, 1), lastPosted = YearMonth.of(2026, 11))

    @Test fun `without a payday the cycle is the calendar month`() {
        assertEquals(Cycle(d("2026-12-01"), d("2027-01-01")), Paydays.cycle(null, emptyList(), d("2026-12-22")))
    }

    @Test fun `the cycle runs from the pay that came in to the day before the next one`() {
        val c = Paydays.cycle(15, listOf(pay("2026-12-15")), d("2026-12-22"))
        assertEquals(d("2026-12-15") to d("2027-01-15"), c.start to c.next)
        assertEquals(24, c.daysLeft(d("2026-12-22")))
        assertFalse(c.late)
    }

    @Test fun `pay that came before the weekend already starts the next stretch`() {
        // 1 January 2027 is a holiday: the bank paid on 31 December.
        val c = Paydays.cycle(1, listOf(pay("2026-12-01"), pay("2026-12-31")), d("2026-12-31"))
        assertEquals(d("2026-12-31") to d("2027-02-01"), c.start to c.next)
    }

    @Test fun `a payday without pay is late for a few days and then given up`() {
        val old = listOf(pay("2026-11-15"))
        val late = Paydays.cycle(15, old, d("2026-12-16"))
        assertTrue(late.late)
        assertEquals(d("2026-11-15") to d("2026-12-21"), late.start to late.next)
        val passed = Paydays.cycle(15, old, d("2026-12-21"))
        assertFalse(passed.late)
        assertEquals(d("2026-12-15") to d("2027-01-15"), passed.start to passed.next)
    }

    @Test fun `pay can be counted back from the month's last bank day`() {
        // December 2026 ends on a Thursday, January 2027 on a Sunday, November 2026 on a Monday.
        val c = Paydays.cycle(-2, listOf(pay("2026-11-29", 75_186)), d("2026-12-23"))
        assertEquals(d("2026-11-29") to d("2026-12-30"), c.start to c.next)
        assertEquals(-2, c.payday)
        assertEquals(d("2027-01-28"), Paydays.cycle(-2, listOf(pay("2026-12-30")), d("2026-12-31")).next)
        assertEquals(d("2027-01-29"), Paydays.cycle(-1, listOf(pay("2026-12-31")), d("2027-01-05")).next)
    }

    @Test fun `the 31st falls on the last day of a short month`() {
        assertEquals(d("2027-02-28"), Paydays.cycle(31, listOf(pay("2027-01-31")), d("2027-02-10")).next)
    }

    @Test fun `the payday is found when months agree, and the opening balance or a gift is not pay`() {
        val records =
            listOf(
                e("2026-10-02", 90_000, Kind.INCOME, "Devir"),
                pay("2026-10-15"),
                pay("2026-11-13", 42_500),
                e("2026-11-20", 1_000, Kind.INCOME, "Hediye"),
                pay("2026-12-15", 43_000),
            )
        assertEquals(FoundPayday(15, lira(43_000), 3), Paydays.find(records, d("2026-12-22")))
        assertNull(Paydays.find(records.take(2), d("2026-12-22")))
        assertNull(Paydays.find(listOf(pay("2026-11-02"), pay("2026-12-20")), d("2026-12-22")))
    }

    @Test fun `pay on the 31st and on the 1st is one habit`() {
        assertEquals(1, Paydays.find(listOf(pay("2026-10-01"), pay("2026-10-30"), pay("2026-12-01")), d("2026-12-22"))?.day)
    }

    @Test fun `only what leaves before the next payday is still owed`() {
        val net = rent.copy(id = 2, category = "İnternet", day = 10, amount = lira(600))
        val today = d("2026-12-22")
        val mid = Paydays.cycle(15, listOf(pay("2026-12-15")), today)
        val dues = Dues.recurring(listOf(rent, net.copy(lastPosted = YearMonth.of(2026, 12))), today, mid)
        assertEquals(listOf(d("2026-12-25") to "Kira", d("2027-01-10") to "İnternet"), dues.map { it.day to it.label })
        // With pay on the 24th the rent is the next pay's business.
        assertEquals(emptyList<Due>(), Dues.recurring(listOf(rent), today, Cycle(d("2026-11-24"), d("2026-12-24"), 24)))
    }

    @Test fun `an overdue payment leaves tomorrow`() {
        val today = d("2026-12-27")
        assertEquals(d("2026-12-28"), Dues.recurring(listOf(rent), today, Paydays.calendar(today)).single().day)
    }

    @Test fun `the card bill is expected from earlier months unless it is paid or told`() {
        val bills = listOf(e("2026-10-08", 5_000, category = "Kredi Kartı"), e("2026-11-08", 6_000, category = "Kredi Kartı"), e("2026-11-20", 400, category = "Kart ödemesi"))
        val today = d("2026-12-03")
        val cycle = Paydays.calendar(today)
        assertEquals(Due(d("2026-12-08"), "Kart ödemesi".let { "Kredi Kartı" }, lira(5_700), guess = true), Dues.card(bills, emptyList(), today, cycle))
        assertNull(Dues.card(bills + e("2026-12-02", 5_500, category = "Kredi Kartı"), emptyList(), today, cycle))
        assertNull(Dues.card(bills, listOf(rent.copy(category = "Kredi kartı")), today, cycle))
        assertNull(Dues.card(bills.take(1), emptyList(), today, cycle))
    }

    @Test fun `the pool shares what is free over the days to payday`() {
        val today = d("2026-12-22")
        val entries = listOf(pay("2026-12-15", 30_000), e("2026-12-20", 1_000), e("2026-12-22", 100))
        val cycle = Paydays.cycle(15, entries, today)
        val plan = PoolPlan(cycle, pocket = lira(100), kept = lira(5_000), expected = listOf(Due(d("2027-01-08"), "Kart", lira(3_000), guess = true)))
        val p = BudgetPool.compute(YearMonth.of(2026, 12), emptyList(), entries, listOf(rent), 0, today, plan)
        assertEquals(lira(29_000), p.balance)
        assertEquals(lira(14_000), p.fixedLeft)
        assertEquals(24, p.daysLeft)
        assertEquals(lira(10_100), p.spendable)
        assertEquals(lira(10_100) / 24, p.limit)
        assertEquals(2, p.dues.size)
    }

    @Test fun `a saving moved in last month's half of the cycle is not kept back again`() {
        val today = d("2027-01-05")
        val months =
            mapOf(
                YearMonth.of(2026, 12) to listOf(pay("2026-12-15"), e("2026-12-16", 5_000, Kind.INVEST, "Birikim")),
                YearMonth.of(2027, 1) to emptyList(),
            )
        val reader =
            PoolReader(
                { listOf(MainMoney.Total(Kind.INCOME, lira(37_000))) },
                { Month(it, emptyList(), months[it].orEmpty()) },
                { emptyList() },
                InMemorySavingShare(lira(5_000)),
                { PoolPlan(Paydays.cycle(15, months.values.flatten(), it)) },
            )
        val p = reader.read(YearMonth.of(2027, 1), today)
        assertEquals(lira(37_000), p.balance)
        assertEquals(0, p.reserved)
        assertEquals(10, p.daysLeft)
    }
}
