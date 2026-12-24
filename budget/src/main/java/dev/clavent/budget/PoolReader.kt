package dev.clavent.budget

import java.time.LocalDate
import java.time.YearMonth

/** The monthly saving share (spec 2026-12-06): one amount in kuruş the agent sets; null = not told yet (counts as 0). */
interface SavingShareStore {
    fun savingShare(): Long?

    fun setSavingShare(v: Long?)
}

class InMemorySavingShare(private var value: Long? = null) : SavingShareStore {
    override fun savingShare(): Long? = value

    override fun setSavingShare(v: Long?) {
        value = v
    }
}

/** Feeds [BudgetPool.compute] from the stores: earlier months' totals, the month's records, fixed costs and the share. */
class PoolReader(
    private val carried: (LocalDate) -> List<MainMoney.Total>,
    private val month: (YearMonth) -> Month,
    private val recurring: () -> List<Recurring>,
    private val share: SavingShareStore,
    /** The pay cycle, the fund and the expected card bill (ADR-0101); the calendar month where nothing is known. */
    private val plan: (LocalDate) -> PoolPlan = { PoolPlan(Paydays.calendar(it)) },
) {
    fun read(
        ym: YearMonth,
        today: LocalDate,
    ): Pool {
        val now = if (ym == YearMonth.from(today)) plan(today) else PoolPlan(Paydays.calendar(today))
        // A pay cycle that began last month also counts what was saved there.
        val before = if (now.cycle.start < ym.atDay(1)) month(ym.minusMonths(1)).entries else emptyList()
        return BudgetPool.compute(ym, carried(ym.atDay(1)), before + month(ym).entries, recurring(), share.savingShare() ?: 0, today, now)
    }

    companion object {
        /** Only the month's own records (the Markdown store has no totals before it, nor fixed costs). */
        fun of(store: BudgetStore): PoolReader = PoolReader({ emptyList() }, store::read, { emptyList() }, InMemorySavingShare())
    }
}
