package dev.clavent.budget

import dev.clavent.assistant.SuggestionRules
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/**
 * The stretch the money has to last (ADR-0101): from the pay that came in until the day before [next]. Without a known
 * payday it is the calendar month, as before. [late]: payday has passed and no pay is written yet.
 */
data class Cycle(
    val start: LocalDate,
    /** The next payday; the money must last until the day before it. */
    val next: LocalDate,
    /** 1 to 31: that day of the month; below zero: counted back over bank days from the month's end, −1 the last one. */
    val payday: Int? = null,
    val late: Boolean = false,
) {
    fun daysLeft(today: LocalDate): Int = ChronoUnit.DAYS.between(today, next).toInt().coerceAtLeast(1)
}

/** A payment that will leave before the next payday. [guess]: worked out from earlier months, not told. */
data class Due(
    val day: LocalDate,
    val label: String,
    val amount: Long,
    val guess: Boolean = false,
    val recurringId: Long = 0,
)

/** What the records say about pay: the day of the month, how much, and how many months agree. */
data class FoundPayday(
    val day: Int,
    val amount: Long,
    val months: Int,
)

object Paydays {
    private const val CARRY = "devir"
    private const val EARLY = 6L
    private const val SAME = 9L
    private const val SPREAD = 3
    private const val WINDOW_MONTHS = 5L
    private const val FRIDAY = 5

    /** How far back from the month's end a payday may be counted. */
    const val FROM_END = 10

    /** How long a missing pay is waited for before the month is planned without it. */
    const val LATE_DAYS = 5L

    fun calendar(today: LocalDate): Cycle = YearMonth.from(today).let { Cycle(it.atDay(1), it.plusMonths(1).atDay(1)) }

    /** Bank days without a holiday list. */
    val WEEKDAYS: (LocalDate) -> Boolean = { it.dayOfWeek.value <= FRIDAY }

    /** The pay's date in [ym]; see [Cycle.payday]. [open] says which days the bank works. */
    fun dateOf(
        ym: YearMonth,
        payday: Int,
        open: (LocalDate) -> Boolean = WEEKDAYS,
    ): LocalDate =
        if (payday > 0) {
            RecurringCatchUp.dateIn(ym, payday)
        } else {
            generateSequence(ym.atEndOfMonth()) { it.minusDays(1) }.filter(open).elementAt(-payday - 1)
        }

    /** The incomes big enough to be a pay: at least half of what a month usually brings. */
    fun pays(
        entries: List<Entry>,
        today: LocalDate,
    ): List<Entry> {
        val income =
            entries.filter {
                it.kind == Kind.INCOME && it.date <= today && it.date > today.minusMonths(WINDOW_MONTHS) &&
                    SuggestionRules.fold(it.category.trim()) != CARRY
            }
        val usual = usual(income) ?: return emptyList()
        return income.filter { it.amount * 2 >= usual }.sortedBy { it.date }
    }

    /** The middle one of the months' largest incomes: one sale or bonus does not make the pays look small. */
    private fun usual(income: List<Entry>): Long? = income.groupBy { YearMonth.from(it.date) }.values.map { l -> l.maxOf { it.amount } }.sorted().let { it.getOrNull((it.size - 1) / 2) }

    /** Null until two months in a row were paid around the same day. */
    fun find(
        entries: List<Entry>,
        today: LocalDate,
    ): FoundPayday? {
        val months = pays(entries, today).groupBy { YearMonth.from(it.date.plusDays(SPREAD.toLong())) }.toSortedMap().values.toList()
        if (months.size < 2) return null
        // Of a month with more than one large income, the one nearest to the usual pay is the pay.
        val usual = usual(months.flatten()) ?: return null
        val pays = months.map { l -> l.minBy { abs(it.amount - usual) } }
        val last = pays.takeLast(3)
        // Counted from the middle of a month, so the 31st and the 1st are neighbours.
        val gaps = last.zipWithNext { a, b -> ChronoUnit.DAYS.between(a.date, b.date) }
        if (gaps.any { it !in MONTH_GAP }) return null
        val day = last.groupingBy { it.date.dayOfMonth }.eachCount().entries.sortedWith(compareByDescending<Map.Entry<Int, Int>> { it.value }.thenByDescending { it.key }).first().key
        return FoundPayday(day, last.last().amount, last.size)
    }

    fun cycle(
        payday: Int?,
        entries: List<Entry>,
        today: LocalDate,
        lateDays: Long = LATE_DAYS,
        open: (LocalDate) -> Boolean = WEEKDAYS,
    ): Cycle {
        if (payday == null) return calendar(today)
        val ym = YearMonth.from(today)
        val nominal = (-2L..2L).map { dateOf(ym.plusMonths(it), payday, open) }
        val prev = nominal.last { it <= today }
        val next = nominal.first { it > today }
        val after = nominal.first { it > next }
        val pays = pays(entries, today)

        fun paid(day: LocalDate) = pays.firstOrNull { it.date in day.minusDays(EARLY)..day.plusDays(SAME) }?.date
        paid(next)?.let { return Cycle(it, after, payday) }
        paid(prev)?.let { return Cycle(it, next, payday) }
        if (today <= prev.plusDays(lateDays)) {
            val before = nominal.last { it < prev }
            return Cycle(before, prev.plusDays(lateDays + 1), payday, late = true)
        }
        return Cycle(prev, next, payday)
    }

    private val MONTH_GAP = 24L..38L
}

object Dues {
    private const val CARD_MONTHS = 3
    private val CARD = Regex("""kredi ?kart|kart (odeme|borc|ekstre)""")

    /** Paying the card bill is a payment of the month, not a day's habit. */
    fun isCard(e: Entry): Boolean = (e.kind == Kind.VARIABLE || e.kind == Kind.FIXED) && CARD.containsMatchIn(SuggestionRules.fold("${e.category} ${e.note}"))

    /** Costs that leave before the next payday; every overdue one, also of the months before, leaves tomorrow. */
    fun recurring(
        recurring: List<Recurring>,
        today: LocalDate,
        cycle: Cycle,
    ): List<Due> =
        generateSequence(YearMonth.from(today)) { it.plusMonths(1) }.takeWhile { !it.atDay(1).isAfter(cycle.next) }
            .flatMap { ym ->
                BudgetPool.fixedLeft(ym, recurring).mapNotNull { r ->
                    val day = RecurringCatchUp.dateIn(ym, r.day)
                    if (day >= cycle.next) null else Due(maxOf(day, today.plusDays(if (day < today) 1 else 0)), r.note.ifBlank { r.category }, r.amount, recurringId = r.id)
                }
            }.plus(missed(recurring, today)).sortedBy { it.day }.toList()

    /** Payments of earlier months still waiting for "paid" or "skip": a new month does not forget them. One never answered here is paid elsewhere. */
    private fun missed(
        recurring: List<Recurring>,
        today: LocalDate,
    ): List<Due> =
        recurring.filter { (it.kind == Kind.FIXED || it.kind == Kind.VARIABLE) && it.lastPosted != null }.flatMap { r ->
            RecurringCatchUp.due(r, today).filter { it < today.withDayOfMonth(1) }.map { Due(today.plusDays(1), r.note.ifBlank { r.category }, r.amount, recurringId = r.id) }
        }

    /** The card bill expected before payday, from the last months' bills; null when it was paid or never seen twice. */
    fun card(
        entries: List<Entry>,
        recurring: List<Recurring>,
        today: LocalDate,
        cycle: Cycle,
    ): Due? {
        if (recurring.any { it.active && CARD.containsMatchIn(SuggestionRules.fold("${it.category} ${it.note}")) }) return null
        val bills = entries.filter { isCard(it) && it.date <= today }.groupBy { YearMonth.from(it.date) }.toSortedMap()
        val ym = YearMonth.from(today)
        val before = bills.filterKeys { it != ym }.values
        val paid = bills[ym].orEmpty()
        // A small payment in between is not the bill: the month counts as paid from half of a usual one on.
        val usual = before.takeIf { it.isNotEmpty() }?.let { l -> median(l.map { m -> m.maxOf { it.amount } }) }
        val settled = paid.isNotEmpty() && (usual == null || paid.maxOf { it.amount } * 2 >= usual)
        val past = (if (settled) bills.entries.toList() else bills.entries.filter { it.key != ym }).takeLast(CARD_MONTHS)
        if (past.size < 2) return null
        // The month's biggest payment sets the day; small extra payments only add to the amount.
        val day = median(past.map { (_, l) -> l.maxBy(Entry::amount).date.dayOfMonth.toLong() }).toInt()
        val label = past.last().value.maxBy(Entry::amount).category
        val month = if (settled) ym.plusMonths(1) else ym
        val due = maxOf(RecurringCatchUp.dateIn(month, day), today.plusDays(1))
        if (due >= cycle.next) return null
        val rest = median(past.map { (_, l) -> l.sumOf { it.amount } }) - if (settled) 0 else paid.sumOf { it.amount }
        return if (rest <= 0) null else Due(due, label, rest, guess = true)
    }

    private fun median(v: List<Long>): Long = v.sorted().let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 }
}
