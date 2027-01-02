package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** G: a category limit warns once at 80% and once at 100% per month; a new month starts clean. */
class LimitAlertsTest {
    private val nov = YearMonth.of(2026, 11)

    private fun e(
        amount: Long,
        cat: String = "Market",
        kind: Kind = Kind.VARIABLE,
    ) = Entry(LocalDate.of(2026, 11, 5), amount, kind, cat, "", "")

    @Test
    fun `the highest threshold reached and not yet sent is due`() {
        assertEquals(80, LimitAlerts.due(85, 100, emptySet()))
        assertEquals(100, LimitAlerts.due(120, 100, emptySet()))
        assertEquals(100, LimitAlerts.due(100, 100, setOf(80)))
        assertNull(LimitAlerts.due(120, 100, setOf(80, 100)))
        assertNull(LimitAlerts.due(90, 100, setOf(80)))
        assertNull(LimitAlerts.due(79, 100, emptySet()))
        assertNull(LimitAlerts.due(10, 0, emptySet()))
    }

    @Test
    fun `check sums the category by folded name, skips income and marks lower thresholds too`() {
        val m = Month(nov, emptyList(), listOf(e(3000, "market"), e(1500), e(9000, "Gelir", Kind.INCOME), e(100, "Ulaşım")))
        val r = LimitAlerts.check(m, mapOf("Market" to 4000L, "Ulaşım" to 1000L), emptySet())
        assertEquals(listOf(LimitAlerts.Alert("Market", 100, 4500, 4000)), r.alerts)
        assertEquals(setOf("2026-11|market|80|4000", "2026-11|market|100|4000"), r.sent)
    }

    @Test
    fun `a sent threshold is not repeated in the month, and last month's marks are dropped`() {
        val m = Month(nov, emptyList(), listOf(e(3300)))
        val first = LimitAlerts.check(m, mapOf("Market" to 4000L), setOf("2026-10|market|80", "2026-10|market|100"))
        assertEquals(listOf(LimitAlerts.Alert("Market", 80, 3300, 4000)), first.alerts)
        assertEquals(setOf("2026-11|market|80|4000"), first.sent)
        assertEquals(emptyList<LimitAlerts.Alert>(), LimitAlerts.check(m, mapOf("Market" to 4000L), first.sent).alerts)
    }

    @Test
    fun `quick limit choices are the 3-month average and 90 percent of it`() {
        val past = listOf(e(3000), e(2400, "market"), e(600), e(5000, "Ulaşım"), e(900, "Gelir", Kind.INCOME))
        assertEquals(listOf(2000L, 1800L), LimitAlerts.suggestions(past, "Market"))
        assertEquals(emptyList<Long>(), LimitAlerts.suggestions(past, "Konut"))
    }
}
