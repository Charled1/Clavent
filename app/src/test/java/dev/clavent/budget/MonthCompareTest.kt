package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/** G: the last six months' income and spending, and which categories grew most since last month. */
class MonthCompareTest {
    private val nov = YearMonth.of(2026, 11)

    private fun e(
        date: String,
        amount: Long,
        cat: String = "Market",
        kind: Kind = Kind.VARIABLE,
    ) = Entry(LocalDate.parse(date), Money.lira(amount), kind, cat, "", "")

    private val entries =
        listOf(
            e("2026-11-03", 4200),
            e("2026-11-04", 15000, "Konut", Kind.FIXED),
            e("2026-11-01", 45000, "Gelir", Kind.INCOME),
            e("2026-11-05", 2000, "Yatırım", Kind.INVEST),
            e("2026-11-06", 900, "Ulaşım"),
            e("2026-10-03", 3000, "market"),
            e("2026-10-04", 15000, "Konut", Kind.FIXED),
            e("2026-10-06", 1200, "Ulaşım"),
            e("2026-10-07", 100, "Eğlence"),
            e("2026-05-07", 999),
        )

    @Test
    fun `six months oldest first, empty months as zero, spending is fixed plus variable`() {
        val t = MonthCompare.totals(entries, nov)
        assertEquals((5L downTo 0).map { nov.minusMonths(it) }, t.map { it.ym })
        assertEquals(MonthCompare.MonthTotal(nov, 4500000, 2010000), t.last())
        assertEquals(MonthCompare.MonthTotal(nov.minusMonths(1), 0, 1930000), t[4])
        assertEquals(0L, t.first().expense)
    }

    @Test
    fun `top increases since last month, folded by name, growth only`() {
        assertEquals(
            listOf(MonthCompare.Increase("Market", 300000, 420000)),
            MonthCompare.topIncreases(entries, nov),
        )
    }

    @Test
    fun `the status line reads both`() {
        val line = MonthCompare.statusLine(entries, nov)
        assertEquals(
            "Son 6 ay (gelir/harcama): 2026-06 0/0 · 2026-07 0/0 · 2026-08 0/0 · 2026-09 0/0 · 2026-10 0/19.300 · 2026-11 45.000/20.100" +
                " — en çok artan: Market +1.200 (3.000→4.200)",
            line,
        )
    }
}
