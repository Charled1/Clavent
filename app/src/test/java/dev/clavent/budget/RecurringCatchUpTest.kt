package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.YearMonth

/** G: a recurring record is due on its day each month (missed months too, at most 12); it is added only when approved. */
class RecurringCatchUpTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun r(
        day: Int,
        start: String,
        end: String? = null,
        active: Boolean = true,
        last: String? = null,
    ) = Recurring(1, "Konut", Kind.FIXED, 1500000, "kira", day, YearMonth.parse(start), end?.let(YearMonth::parse), active, last?.let(YearMonth::parse))

    private fun d(s: String) = LocalDate.parse(s)

    @Test
    fun `due on its day, not before`() {
        assertEquals(listOf(d("2026-11-14")), RecurringCatchUp.due(r(14, "2026-11"), d("2026-11-14")))
        assertEquals(emptyList<LocalDate>(), RecurringCatchUp.due(r(14, "2026-11"), d("2026-11-13")))
    }

    @Test
    fun `missed months come once each, after the last posted month`() {
        assertEquals(
            listOf(d("2026-08-05"), d("2026-09-05"), d("2026-10-05"), d("2026-11-05")),
            RecurringCatchUp.due(r(5, "2026-08"), d("2026-11-20")),
        )
        assertEquals(listOf(d("2026-11-05")), RecurringCatchUp.due(r(5, "2026-08", last = "2026-10"), d("2026-11-20")))
        assertEquals(emptyList<LocalDate>(), RecurringCatchUp.due(r(5, "2026-08", last = "2026-11"), d("2026-11-20")))
    }

    @Test
    fun `day 31 falls on a short month's last day`() {
        assertEquals(
            listOf(d("2027-01-31"), d("2027-02-28"), d("2027-03-31")),
            RecurringCatchUp.due(r(31, "2027-01"), d("2027-03-31")),
        )
    }

    @Test
    fun `paused, ended and long-missed records`() {
        assertEquals(emptyList<LocalDate>(), RecurringCatchUp.due(r(5, "2026-08", active = false), d("2026-11-20")))
        assertEquals(listOf(d("2026-08-05"), d("2026-09-05")), RecurringCatchUp.due(r(5, "2026-08", end = "2026-09"), d("2026-11-20")))
        val long = RecurringCatchUp.due(r(1, "2025-01"), d("2026-08-02"))
        assertEquals(RecurringCatchUp.MAX_MONTHS, long.size)
        assertEquals(d("2026-08-01"), long.last())
    }

    @Test
    fun `nothing is added until approved, approving twice adds once, marked recurring`() {
        val dir = tmp.newFolder("Bütçe")
        val store = BudgetFile({ dir })
        val rules = MemoryRules(store)
        val id = rules.saveRecurring(r(5, "2026-10").copy(id = 0))
        val pending = RecurringCatchUp.pending(rules, d("2026-11-20"))
        assertEquals(listOf(d("2026-10-05"), d("2026-11-05")), pending.single().dates)
        assertEquals(0, store.read(YearMonth.of(2026, 11)).entries.size)
        assertEquals(2, RecurringCatchUp.approve(rules, id, d("2026-11-20")))
        assertEquals(0, RecurringCatchUp.approve(rules, id, d("2026-11-21")))
        assertEquals(listOf(1500000L), store.read(YearMonth.of(2026, 11)).entries.map { it.amount })
        assertEquals(1, store.read(YearMonth.of(2026, 10)).entries.size)
        assertEquals(emptyList<RecurringCatchUp.Pending>(), RecurringCatchUp.pending(rules, d("2026-11-21")))
    }

    @Test
    fun `skipping passes the due months without adding records`() {
        val dir = tmp.newFolder("Bütçe")
        val store = BudgetFile({ dir })
        val rules = MemoryRules(store)
        val id = rules.saveRecurring(r(5, "2026-11").copy(id = 0))
        RecurringCatchUp.skip(rules, id, d("2026-11-20"))
        assertEquals(0, store.read(YearMonth.of(2026, 11)).entries.size)
        assertEquals(YearMonth.of(2026, 11), rules.recurring().single().lastPosted)
        assertEquals(emptyList<RecurringCatchUp.Pending>(), RecurringCatchUp.pending(rules, d("2026-11-20")))
    }

    @Test
    fun `a payment made early is written today and closes its month, an overdue one keeps its own day`() {
        val dir = tmp.newFolder("Bütçe")
        val store = BudgetFile({ dir })
        val rules = MemoryRules(store)
        val id = rules.saveRecurring(r(25, "2026-12").copy(id = 0))
        RecurringCatchUp.paid(rules, rules.recurring().single { it.id == id }, d("2026-12-25"), d("2026-12-22"))
        assertEquals(listOf(d("2026-12-22")), store.read(YearMonth.of(2026, 12)).entries.map { it.date })
        assertEquals(YearMonth.of(2026, 12), rules.recurring().single().lastPosted)
        // January's day has passed when it is marked paid.
        RecurringCatchUp.paid(rules, rules.recurring().single(), d("2027-01-28"), d("2027-01-27"))
        assertEquals(listOf(d("2027-01-25")), store.read(YearMonth.of(2027, 1)).entries.map { it.date })
    }

    @Test
    fun `repeating a saved record starts after its own month`() {
        val e = Entry(d("2026-11-14"), 300, Kind.VARIABLE, "Market", "abonelik", "")
        val r = RecurringCatchUp.fromEntry(e)
        assertEquals(14, r.day)
        assertEquals(YearMonth.of(2026, 11), r.start)
        assertEquals(emptyList<LocalDate>(), RecurringCatchUp.due(r, d("2026-11-30")))
        assertEquals(listOf(d("2026-12-14")), RecurringCatchUp.due(r, d("2026-12-14")))
    }
}
