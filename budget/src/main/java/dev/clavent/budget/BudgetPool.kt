package dev.clavent.budget

import dev.clavent.assistant.SuggestionRules
import java.time.LocalDate
import java.time.YearMonth

/**
 * One month seen from the single pool (spec 2026-12-06): the main balance in its parts, what this month still owes,
 * and today's number. [daysLeft] is 0 outside the current month (no today ring).
 */
data class Pool(
    val carried: Long,
    val income: Long,
    val out: Long,
    val fixedLeft: Long,
    val fixedLeftCount: Int,
    val savingShare: Long,
    val savingMoved: Long,
    /** Free until month end (today's spending added back); never below 0. */
    val spendable: Long,
    /** How much is missing to pay what is left and keep the saving; 0 when it fits. */
    val shortfall: Long,
    val daysLeft: Int,
    val limit: Long,
    val todaySpent: Long,
    val todayLeft: Long,
    /** At least one record exists (carried over or this month). */
    val known: Boolean,
    /** What the money in the fund has earned on top of the records (ADR-0101); part of the balance. */
    val pocket: Long = 0,
    /** Savings the user keeps untouched: in the balance, never spendable. */
    val kept: Long = 0,
    /** Current month only: the stretch the daily number is worked out for. */
    val cycle: Cycle? = null,
    val dues: List<Due> = emptyList(),
) {
    val balance: Long get() = carried + income - out + pocket

    /** The part of this month's saving not moved yet: it stays in the balance but is not spendable. */
    val reserved: Long get() = if (daysLeft > 0 && cycle?.late != true) (savingShare - savingMoved).coerceAtLeast(0) else 0

    /** What is free until month end right now (today spent taken out); the bar part, so the parts add up to [balance]. */
    val freeNow: Long get() = (spendable - todaySpent).coerceAtLeast(0)

    val overspent: Boolean get() = daysLeft > 0 && todayLeft < 0
}

object BudgetPool {
    /** A saving move is an investment record in this category; its note names where it went. */
    const val SAVING_CATEGORY = "Birikim"

    fun isSavingMove(e: Entry): Boolean = e.kind == Kind.INVEST && SuggestionRules.fold(e.category.trim()) == SuggestionRules.fold(SAVING_CATEGORY)

    /** Active costs of [ym] with a known day and amount that are not yet added for it: fixed ones and repeating spending alike. */
    fun fixedLeft(
        ym: YearMonth,
        recurring: List<Recurring>,
    ): List<Recurring> =
        recurring.filter { r ->
            r.active && (r.kind == Kind.FIXED || r.kind == Kind.VARIABLE) && !r.start.isAfter(ym) && (r.end == null || !r.end.isBefore(ym)) &&
                (r.lastPosted == null || r.lastPosted.isBefore(ym))
        }

    fun compute(
        ym: YearMonth,
        carried: List<MainMoney.Total>,
        entries: List<Entry>,
        recurring: List<Recurring>,
        savingShare: Long,
        today: LocalDate,
        /** Everything the pay cycle adds; the calendar month without it. */
        plan: PoolPlan = PoolPlan(Paydays.calendar(today)),
    ): Pool {
        val own = entries.filter { YearMonth.from(it.date) == ym }
        // Pay written for a day that has not come is not in the pocket yet; spending written ahead is already promised.
        val here = own.filterNot { it.kind == Kind.INCOME && it.date > today }
        val split = MainMoney.split(carried, here.map { MainMoney.Dated(it.kind, it.amount, it.date) })
        val from = if (ym == YearMonth.from(today)) plan.cycle.start else ym.atDay(1)
        val moved = entries.filter { isSavingMove(it) && it.date >= from && it.date < ym.plusMonths(1).atDay(1) }.sumOf { it.amount }
        val known = carried.isNotEmpty() || own.isNotEmpty()
        if (ym != YearMonth.from(today)) {
            return Pool(split.carried, split.income, split.out, 0, 0, savingShare, moved, split.balance.coerceAtLeast(0), 0, 0, 0, 0, 0, known)
        }
        val cycle = plan.cycle
        val left = Dues.recurring(recurring, today, cycle) + plan.expected
        val fixed = left.sumOf { it.amount }
        // Before a late pay arrives the old pay's saving is settled; the new share waits for the new pay.
        val reserved = if (cycle.late) 0 else (savingShare - moved).coerceAtLeast(0)
        // The card bill was the month's to pay, not the day's: it lowers the balance, never today's part.
        val todaySpent = own.filter { it.kind == Kind.VARIABLE && it.date == today && it.source != EntrySource.RECURRING && !Dues.isCard(it) }.sumOf { it.amount }
        val base = split.balance + plan.pocket - plan.kept + todaySpent - fixed - reserved
        val spendable = base.coerceAtLeast(0)
        val daysLeft = cycle.daysLeft(today)
        val limit = spendable / daysLeft
        return Pool(
            carried = split.carried,
            income = split.income,
            out = split.out,
            fixedLeft = fixed,
            fixedLeftCount = left.size,
            savingShare = savingShare,
            savingMoved = moved,
            spendable = spendable,
            shortfall = (todaySpent - base).coerceAtLeast(0),
            daysLeft = daysLeft,
            limit = limit,
            todaySpent = todaySpent,
            todayLeft = limit - todaySpent,
            known = known,
            pocket = plan.pocket,
            kept = plan.kept,
            cycle = cycle,
            dues = left.sortedBy { it.day },
        )
    }
}

/** What the pay cycle knows beyond the month's records. */
data class PoolPlan(
    val cycle: Cycle,
    val pocket: Long = 0,
    val kept: Long = 0,
    val expected: List<Due> = emptyList(),
)
