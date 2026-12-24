package dev.clavent.budget

import dev.clavent.assistant.SuggestionRules
import java.time.YearMonth

/** G: the last months' income and spending (fixed + variable, as on the Summary) and the categories that grew most. */
object MonthCompare {
    const val MONTHS = 6

    data class MonthTotal(val ym: YearMonth, val income: Long, val expense: Long)

    data class Increase(val category: String, val before: Long, val now: Long)

    private fun isSpending(k: Kind) = k == Kind.FIXED || k == Kind.VARIABLE

    /** [months] months ending at [now], oldest first; a month without records is zero. */
    fun totals(
        entries: List<Entry>,
        now: YearMonth,
        months: Int = MONTHS,
    ): List<MonthTotal> {
        val byMonth = entries.groupBy { YearMonth.from(it.date) }
        return (months - 1 downTo 0).map { back ->
            val ym = now.minusMonths(back.toLong())
            val list = byMonth[ym].orEmpty()
            MonthTotal(ym, list.filter { it.kind == Kind.INCOME }.sumOf { it.amount }, list.filter { isSpending(it.kind) }.sumOf { it.amount })
        }
    }

    /** Spending categories that grew from last month to [now], largest growth first. */
    fun topIncreases(
        entries: List<Entry>,
        now: YearMonth,
        n: Int = 3,
    ): List<Increase> {
        fun sums(ym: YearMonth) =
            entries.filter { YearMonth.from(it.date) == ym && isSpending(it.kind) }
                .groupBy { SuggestionRules.fold(it.category.trim()) }
        val cur = sums(now)
        val prev = sums(now.minusMonths(1))
        return cur.mapNotNull { (key, list) ->
            val before = prev[key].orEmpty().sumOf { it.amount }
            val after = list.sumOf { it.amount }
            if (after > before) Increase(list.first().category.trim(), before, after) else null
        }.sortedByDescending { it.now - it.before }.take(n)
    }

    /** One line for budget_status. */
    fun statusLine(
        entries: List<Entry>,
        now: YearMonth,
    ): String {
        val t = totals(entries, now).joinToString(" · ") { "${it.ym} ${Money.format(it.income)}/${Money.format(it.expense)}" }
        val inc = topIncreases(entries, now)
        return "Son 6 ay (gelir/harcama): $t" +
            if (inc.isEmpty()) {
                ""
            } else {
                " — en çok artan: " +
                    inc.joinToString(", ") { "${it.category} +${Money.format(it.now - it.before)} (${Money.format(it.before)}→${Money.format(it.now)})" }
            }
    }
}
