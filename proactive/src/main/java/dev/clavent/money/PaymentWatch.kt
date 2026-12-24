package dev.clavent.money

import dev.clavent.assistant.SuggestionRules
import dev.clavent.budget.Dues
import dev.clavent.budget.Entry
import dev.clavent.budget.Kind
import dev.clavent.budget.Recurring
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** A payment that comes back every month and is not kept as one. */
data class FoundPayment(
    val name: String,
    val category: String,
    val amount: Long,
    val day: Int,
    val times: Int,
    val last: LocalDate,
)

data class RaisedPayment(
    val recurringId: Long,
    val name: String,
    val from: Long,
    val to: Long,
) {
    val yearly: Long get() = (to - from) * 12
}

/** What the payments themselves say: one more to keep, one that got dearer. */
object PaymentWatch {
    private const val TIMES = 3
    private const val SPREAD = 0.12
    private const val RAISE = 1.04
    private const val FRESH = 40L
    private val gap = 25L..36L

    private fun key(
        category: String,
        note: String,
    ) = SuggestionRules.fold(note.ifBlank { category }.trim())

    fun found(
        entries: List<Entry>,
        recurring: List<Recurring>,
        today: LocalDate,
    ): List<FoundPayment> {
        val known = recurring.flatMap { listOf(key(it.category, it.note), SuggestionRules.fold(it.category.trim())) }.toSet()
        return entries.filter { (it.kind == Kind.FIXED || it.kind == Kind.VARIABLE) && !Dues.isCard(it) && it.date <= today }
            .groupBy { key(it.category, it.note) }
            .filterKeys { it.isNotBlank() && it !in known }
            .mapNotNull { (_, l) ->
                val last = l.sortedBy { it.date }.takeLast(TIMES)
                val gaps = last.zipWithNext { a, b -> ChronoUnit.DAYS.between(a.date, b.date) }
                val newest = last.last()
                val steady = last.all { abs(it.amount - newest.amount) <= newest.amount * SPREAD }
                if (last.size < TIMES || gaps.any { it !in gap } || !steady || newest.date < today.minusDays(FRESH)) return@mapNotNull null
                FoundPayment(newest.note.ifBlank { newest.category }, newest.category, newest.amount, newest.date.dayOfMonth, l.size, newest.date)
            }.sortedByDescending { it.amount }
    }

    /** The last two payments of a kept one differ, or the last one is dearer than what is kept. */
    fun raised(
        entries: List<Entry>,
        recurring: List<Recurring>,
    ): List<RaisedPayment> =
        recurring.filter { it.active && it.kind == Kind.FIXED }.mapNotNull { r ->
            val name = key(r.category, r.note)
            val own = entries.filter { it.kind == Kind.FIXED && key(it.category, it.note) == name }.sortedBy { it.date }.takeLast(2)
            val to = own.lastOrNull()?.amount ?: return@mapNotNull null
            val from = if (to > r.amount) r.amount else own.first().amount
            if (to < from * RAISE) null else RaisedPayment(r.id, r.note.ifBlank { r.category }, from, to)
        }
}
