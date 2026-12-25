package dev.clavent.money

import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.Cycle
import dev.clavent.budget.Dues
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.budget.Money
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** What the money of one category went to: a note, how often, how much. */
data class SpentOn(
    val name: String,
    val times: Int,
    val total: Long,
)

/** One category of this stretch, day by day, against the same days of earlier ones. */
data class CategoryStory(
    val spent: Long,
    /** Null while no earlier stretch is known. */
    val usual: Long?,
    /** The running total from the first day until today. */
    val running: List<Long>,
    /** Lowest and highest running total of the earlier stretches, for every day of this one; empty when none is known. */
    val band: List<LongRange>,
    /** Average of a Monday, a Tuesday…; over the last twelve weeks. */
    val weekdays: List<Long>,
    /** The day that costs clearly more than the others. */
    val peak: DayOfWeek?,
    val top: List<SpentOn>,
    /** An ordinary day of this category. */
    val perDay: Long,
) {
    /** What a [limit] leaves for each of the [daysLeft] days, and how much more is kept by payday than at the usual pace. */
    fun limited(
        limit: Long,
        daysLeft: Int,
    ): Pair<Long, Long> = (limit - spent).coerceAtLeast(0) / daysLeft.coerceAtLeast(1) to perDay * daysLeft - (limit - spent)

    companion object {
        private const val STRETCHES = 3L
        private const val HISTORY = 84L
        private const val WARM_UP = 5L
        private const val TOP = 6
        private const val PEAK = 1.4

        fun of(
            entries: List<Entry>,
            name: String,
            cycle: Cycle,
            today: LocalDate,
        ): CategoryStory {
            val key = SuggestionRules.fold(name.trim())
            val spend = entries.filter { it.kind == Kind.VARIABLE && !Dues.isCard(it) && it.date <= today }
            val own = spend.filter { SuggestionRules.fold(it.category.trim().ifBlank { Categories.OTHER }) == key }
            val length = ChronoUnit.DAYS.between(cycle.start, cycle.next).toInt().coerceAtLeast(1)
            val done = ChronoUnit.DAYS.between(cycle.start, today).toInt() + 1

            fun running(
                from: LocalDate,
                days: Int,
            ): List<Long> {
                val byDay = own.groupBy { it.date }
                return (0 until days).runningFold(0L) { sum, i -> sum + byDay[from.plusDays(i.toLong())].orEmpty().sumOf { it.amount } }.drop(1)
            }
            val first = spend.minOfOrNull { it.date }
            val earlier = (1..STRETCHES).map { cycle.start.minusMonths(it) }.filter { first != null && first <= it.plusDays(WARM_UP) }.map { running(it, length) }
            val now = running(cycle.start, done)
            val from = maxOf(first ?: today, today.minusDays(HISTORY))
            val days = generateSequence(from) { it.plusDays(1) }.takeWhile { it < today }.toList()
            val sums = own.filter { it.date in from..today.minusDays(1) }.groupBy { it.date }.mapValues { (_, l) -> l.sumOf { it.amount } }
            val weekdays = DayOfWeek.entries.map { w -> days.filter { it.dayOfWeek == w }.let { l -> if (l.isEmpty()) 0 else l.sumOf { sums[it] ?: 0 } / l.size } }
            val best = weekdays.indices.maxByOrNull { weekdays[it] } ?: 0
            val rest = weekdays.filterIndexed { i, _ -> i != best }.average()
            return CategoryStory(
                spent = now.lastOrNull() ?: 0,
                usual = if (earlier.isEmpty()) null else earlier.map { it[(done - 1).coerceIn(it.indices)] }.average().toLong(),
                running = now,
                band = if (earlier.isEmpty()) emptyList() else (0 until length).map { i -> earlier.map { it[i] }.let { it.min()..it.max() } },
                weekdays = weekdays,
                peak = if (days.size >= Outlooks.MIN_DAYS && weekdays[best] > 0 && weekdays[best] > rest * PEAK) DayOfWeek.entries[best] else null,
                top =
                    own.filter { it.date >= cycle.start }.groupBy { SuggestionRules.fold(it.note.trim()) }.values
                        .map { l -> SpentOn(l.last().note.trim(), l.size, l.sumOf { it.amount }) }.sortedByDescending { it.total }.take(TOP),
                perDay = if (days.isEmpty()) 0 else sums.values.sum() / days.size,
            )
        }
    }
}

/** "Öğle yemeği 280": the note and the amount of a line typed in a hurry. */
data class QuickWords(
    val note: String,
    val amount: Long,
) {
    companion object {
        private val NUMBER = Regex("""(?<![\p{L}\d])₺?\s?(\d{1,3}(?:\.\d{3})+(?:,\d{1,2})?|\d+(?:[.,]\d{1,2})?)\s?(?:tl|lira|₺)?(?![\p{L}\d])""", RegexOption.IGNORE_CASE)

        /** The last number is the amount ("2 kahve 145"); null without one. */
        fun read(text: String): QuickWords? {
            val m = NUMBER.findAll(text).lastOrNull() ?: return null
            val amount = Money.parse(m.groupValues[1])?.takeIf { it > 0 } ?: return null
            return QuickWords((text.removeRange(m.range)).replace(Regex("""\s+"""), " ").trim(' ', ',', '-', ':'), amount)
        }

        /** Where this note was filed before, or a category named in it; null: ask. */
        fun category(
            note: String,
            entries: List<Entry>,
            names: List<String>,
        ): String? {
            val key = SuggestionRules.fold(note.trim())
            if (key.isBlank()) return null
            val spend = entries.filter { it.kind == Kind.VARIABLE }

            fun most(l: List<Entry>) = l.groupingBy { it.category }.eachCount().maxByOrNull { it.value }?.key
            return most(spend.filter { SuggestionRules.fold(it.note.trim()) == key })
                ?: names.firstOrNull { n -> SuggestionRules.fold(n).split(' ', '&').any { it.length > 2 && key.split(' ').contains(it) } }
                ?: key.split(' ').filter { it.length > 3 }.firstNotNullOfOrNull { w -> most(spend.filter { SuggestionRules.fold(it.note).split(' ').contains(w) }) }
        }
    }
}
