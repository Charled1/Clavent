package dev.clavent.budget

import java.time.LocalDate
import java.time.YearMonth

/**
 * G: a recurring record is due on its day each month (a shorter month uses its last day). Nothing is added on its own:
 * the user approves (adds) or skips the due months (spec 2026-11-29, user decision). Missed months count once, at most
 * [MAX_MONTHS]; `last_posted_ym` keeps a month from being added twice.
 */
object RecurringCatchUp {
    const val MAX_MONTHS = 12

    data class Pending(val recurring: Recurring, val dates: List<LocalDate>)

    fun dateIn(
        ym: YearMonth,
        day: Int,
    ): LocalDate = ym.atDay(day.coerceIn(1, ym.lengthOfMonth()))

    /** The dates of [r] due by [today] and not yet added or skipped, oldest first. */
    fun due(
        r: Recurring,
        today: LocalDate,
    ): List<LocalDate> {
        if (!r.active) return emptyList()
        val first = r.lastPosted?.plusMonths(1)?.let { if (it.isBefore(r.start)) r.start else it } ?: r.start
        var last = YearMonth.from(today)
        if (today.isBefore(dateIn(last, r.day))) last = last.minusMonths(1)
        r.end?.let { if (it.isBefore(last)) last = it }
        if (first.isAfter(last)) return emptyList()
        val months = generateSequence(first) { it.plusMonths(1) }.takeWhile { !it.isAfter(last) }.toList().takeLast(MAX_MONTHS)
        return months.map { dateIn(it, r.day) }
    }

    /** The next date [r] will be due after what is already added or skipped; null once its last month is behind. */
    fun next(
        r: Recurring,
        today: LocalDate,
    ): LocalDate? {
        due(r, today).firstOrNull()?.let { return it }
        val after = r.lastPosted?.plusMonths(1)?.let { if (it.isBefore(r.start)) r.start else it } ?: r.start
        val ym = if (after.isBefore(YearMonth.from(today))) YearMonth.from(today) else after
        val d = dateIn(ym, r.day)
        val next = if (d.isBefore(today)) dateIn(ym.plusMonths(1), r.day) else d
        return next.takeIf { r.end == null || !YearMonth.from(it).isAfter(r.end) }
    }

    /** "Repeat every month" on a saved record: same day each month, starting after the record's own month. */
    fun fromEntry(e: Entry): Recurring =
        Recurring(
            category = e.category,
            kind = e.kind,
            amount = e.amount,
            note = e.note,
            day = e.date.dayOfMonth,
            start = YearMonth.from(e.date),
            lastPosted = YearMonth.from(e.date),
        )

    fun pending(
        rules: BudgetRules,
        today: LocalDate,
    ): List<Pending> = rules.recurring().mapNotNull { r -> due(r, today).takeIf { it.isNotEmpty() }?.let { Pending(r, it) } }

    /** Adds [id]'s due records (source RECURRING); returns how many. */
    fun approve(
        rules: BudgetRules,
        id: Long,
        today: LocalDate,
    ): Int {
        val r = rules.recurring().firstOrNull { it.id == id } ?: return 0
        val dates = due(r, today)
        if (dates.isEmpty()) return 0
        val entries = dates.map { Entry(it, r.amount, r.kind, r.category, r.note, "", source = EntrySource.RECURRING) }
        rules.postRecurring(id, entries, YearMonth.from(dates.last()))
        return entries.size
    }

    /** "Paid" on a coming payment: months already due are added on their own days, one paid early is written today. */
    fun paid(
        rules: BudgetRules,
        r: Recurring,
        day: LocalDate,
        today: LocalDate,
    ) {
        if (approve(rules, r.id, today) > 0) return
        val ym = YearMonth.from(day).let { if (dateIn(it, r.day) > day) it.minusMonths(1) else it }
        rules.postRecurring(r.id, listOf(Entry(today, r.amount, r.kind, r.category, r.note, "", source = EntrySource.RECURRING)), ym)
    }

    /** Passes [id]'s due months without adding records. */
    fun skip(
        rules: BudgetRules,
        id: Long,
        today: LocalDate,
    ) {
        val r = rules.recurring().firstOrNull { it.id == id } ?: return
        val dates = due(r, today)
        if (dates.isNotEmpty()) rules.postRecurring(id, emptyList(), YearMonth.from(dates.last()))
    }
}
