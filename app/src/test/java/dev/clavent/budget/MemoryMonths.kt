package dev.clavent.budget

import java.io.IOException
import java.time.YearMonth

/** Months in memory; like the real store, a month without data of its own opens with the plan of the month before. */
class MemoryMonths(private val broken: Boolean = false) : BudgetStore {
    val months = mutableMapOf<YearMonth, Month>()

    override fun exists(ym: YearMonth) = ym in months

    override fun read(ym: YearMonth): Month = months[ym] ?: Month(ym, months[ym.minusMonths(1)]?.plan.orEmpty(), emptyList())

    override fun update(
        ym: YearMonth,
        change: (Month) -> Month,
    ): Month {
        if (broken) throw IOException("disk full")
        return change(read(ym)).also { months[ym] = it }
    }
}
