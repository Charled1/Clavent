package dev.clavent.money

import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.Cycle
import dev.clavent.budget.Due
import dev.clavent.budget.Dues
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.budget.MainMoney
import dev.clavent.budget.Money
import dev.clavent.budget.Pool
import dev.clavent.country.Home
import dev.clavent.signal.BalanceForecast
import dev.clavent.signal.DaySeries
import dev.clavent.signal.Forecast
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** The question behind "what if": nothing in it is ever written. */
data class Trial(
    /** Spent at once, today. */
    val once: Long = 0,
    /** Category → how many percent less is spent there from now on. */
    val cut: Map<String, Int> = emptyMap(),
    /** Payments put off until after payday, by label. */
    val later: Set<String> = emptySet(),
) {
    val empty: Boolean get() = once == 0L && cut.isEmpty() && later.isEmpty()
}

data class CycleOutlook(
    /** What the days can have until payday; once today is past its share, what the days after today can have. */
    val perDay: Long,
    /** Null while fewer than two weeks of spending are known. */
    val forecast: BalanceForecast?,
    val daysLeft: Int,
    /** Missing for the known payments; 0 when they fit. */
    val missing: Long,
    /** What today still has of its share; negative once today went past it. Going past is allowed: the other days pay for it. */
    val todayLeft: Long,
) {
    /** How far today went past its share; 0 while it has not. On the last day there is no other day to take it from. */
    val over: Long get() = if (daysLeft > 1) (-todayLeft).coerceAtLeast(0) else 0

    /** 0..100 */
    val risk: Int? get() = forecast?.let { Math.round(it.belowZero * PERCENT).toInt() }

    private companion object {
        const val PERCENT = 100
    }
}

/** The balance day by day since the last pay, for the solid part of the line. */
data class PastDay(
    val day: LocalDate,
    val balance: Long,
    val spent: Long,
)

object Outlooks {
    private const val KURUS = 100.0

    /** The days' own spending: the card bill is a payment, and so is anything recorded as fixed. */
    fun habit(
        entries: List<Entry>,
        today: LocalDate,
        cut: Map<String, Int> = emptyMap(),
    ): DaySeries {
        val own = entries.filter { it.kind == Kind.VARIABLE && !Dues.isCard(it) && it.date in today.minusDays(HISTORY)..today }
        val first = own.minOfOrNull { it.date } ?: return DaySeries("habit", emptyMap(), adds = true)
        val folded = cut.mapKeys { SuggestionRules.fold(it.key.trim()) }
        val sums =
            own.groupBy { it.date }.mapValues { (_, l) ->
                l.sumOf { e -> e.amount * (PERCENT - (folded[SuggestionRules.fold(e.category.trim())] ?: 0)) / PERCENT } / KURUS
            }
        val days = generateSequence(first) { it.plusDays(1) }.takeWhile { it <= today }
        return DaySeries("habit", days.associateWith { sums[it] ?: 0.0 }, adds = true)
    }

    /** An ordinary day's spending over the last months; null with too few days. */
    fun perDay(
        entries: List<Entry>,
        today: LocalDate,
    ): Long? {
        val past = habit(entries, today).before(today)
        return if (past.size < MIN_DAYS) null else (past.map { it.second }.average() * KURUS).toLong()
    }

    fun of(
        pool: Pool,
        entries: List<Entry>,
        today: LocalDate,
        trial: Trial = Trial(),
    ): CycleOutlook {
        val cycle = pool.cycle ?: Cycle(today, today.plusDays(1))
        val dues = pool.dues.filter { it.label !in trial.later }
        val free = pool.balance - pool.kept - pool.reserved - trial.once
        val left = free - dues.sumOf { it.amount }
        // Today shares too, with what it already spent added back. Once today has used up its share, only the other days
        // are left to divide what is there; on the last day it is simply what is there.
        val days = cycle.daysLeft(today)
        // A sum tried out is spent today, so the answer before saving is the one the page gives after it.
        val spent = pool.todaySpent + trial.once
        val share = (left + spent) / days
        val perDay =
            if (days <= 1) {
                left
            } else if (spent > share) {
                left / (days - 1)
            } else {
                share
            }
        val forecast =
            Forecast.balance(
                (pool.balance - pool.kept - trial.once) / KURUS,
                habit(entries, today, trial.cut),
                dues.map { it.day to it.amount / KURUS },
                today,
                cycle.next.minusDays(1),
            )
        return CycleOutlook(perDay, forecast, days, (-left).coerceAtLeast(0), if (days <= 1) left else share - spent)
    }

    /** Rebuilt backwards from today's balance, so it always meets the dot. */
    fun past(
        pool: Pool,
        entries: List<Entry>,
        today: LocalDate,
    ): List<PastDay> {
        val start = pool.cycle?.start ?: return emptyList()
        val byDay = entries.filter { it.date in start..today }.groupBy { it.date }
        var balance = pool.balance
        val out = ArrayDeque<PastDay>()
        for (day in generateSequence(today) { it.minusDays(1) }.takeWhile { it >= start }) {
            val own = byDay[day].orEmpty()
            out.addFirst(PastDay(day, balance, own.filter { it.kind == Kind.VARIABLE && !Dues.isCard(it) }.sumOf { it.amount }))
            balance -= own.sumOf { MainMoney.sign(it.kind) * it.amount }
        }
        return out.toList()
    }

    const val MIN_DAYS = 14
    private const val HISTORY = 84L
    private const val PERCENT = 100
}

/** One category of this stretch beside what is usual by this day. */
data class CategoryUse(
    val name: String,
    val spent: Long,
    /** Null while no earlier month is known. */
    val usual: Long?,
    val limit: Long?,
) {
    val over: Long get() = if (usual != null && spent > usual * 115 / 100 && spent - usual >= NOTICE) spent - usual else 0

    private companion object {
        /** Less than this is noise and not worth a word: ₺100, €10. */
        val NOTICE: Long get() = Home.now.pocket * 2 * Money.one
    }
}

object Categories {
    private const val MONTHS = 3L

    /** Spending since [cycle] began, against the same number of days after earlier starts. */
    fun of(
        entries: List<Entry>,
        cycle: Cycle,
        today: LocalDate,
        limits: Map<String, Long>,
    ): List<CategoryUse> {
        val spend = entries.filter(::counts)
        val span = ChronoUnit.DAYS.between(cycle.start, today)
        val now = spend.filter { it.date in cycle.start..today }.groupBy(::name).mapValues { (_, l) -> l.sumOf { it.amount } }
        val first = spend.minOfOrNull { it.date }
        val windows =
            (1..MONTHS).map { cycle.start.minusMonths(it) }.filter { first != null && first <= it.plusDays(WARM_UP) }.map { it..it.plusDays(span) }
        val usual =
            if (windows.isEmpty()) {
                emptyMap()
            } else {
                windows.flatMap { w -> spend.filter { it.date in w } }.groupBy(::name).mapValues { (_, l) -> l.sumOf { it.amount } / windows.size }
            }
        val names = (now.keys + limits.keys.filter { k -> now.keys.none { SuggestionRules.fold(it) == SuggestionRules.fold(k) } }).distinct()
        val folded = limits.mapKeys { SuggestionRules.fold(it.key.trim()) }
        return names.map { CategoryUse(it, now[it] ?: 0, if (windows.isEmpty()) null else usual[it] ?: 0, folded[SuggestionRules.fold(it)]) }
            .sortedByDescending { it.spent }
    }

    private fun counts(e: Entry) = e.kind == Kind.VARIABLE && !Dues.isCard(e)

    private fun name(e: Entry) = e.category.trim().ifBlank { OTHER }

    /** What went out in one category on each day, by the same rule as [of]; a day without it is a zero. */
    fun daily(
        entries: List<Entry>,
        category: String,
        from: LocalDate,
        today: LocalDate,
    ): Map<LocalDate, Long> {
        val own = SuggestionRules.fold(category.trim())
        val all = entries.filter { counts(it) && it.date in from..today }
        val start = all.minOfOrNull { it.date } ?: return emptyMap()
        val sums = all.filter { SuggestionRules.fold(name(it)) == own }.groupBy { it.date }.mapValues { (_, l) -> l.sumOf { it.amount } }
        return generateSequence(start) { it.plusDays(1) }.takeWhile { it <= today }.associateWith { sums[it] ?: 0 }
    }

    const val OTHER = "Diğer"
    private const val WARM_UP = 5L
}

/** A payment as the reader of a list sees it, whatever it comes from. */
fun List<Due>.total(): Long = sumOf { it.amount }
