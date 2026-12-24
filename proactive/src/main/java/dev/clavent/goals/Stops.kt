package dev.clavent.goals

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** A smaller goal the user may choose instead of the one that did not work out. Worked out from the records, not by the model. */
sealed interface Smaller {
    data class Days(val perWeek: Int) : Smaller

    /** Kuruş; it changes the saving goal in the budget, so it happens only with the user's tap. */
    data class Target(val amount: Long) : Smaller

    data class Later(val due: LocalDate) : Smaller

    /** Nothing to count down: the agent drafts a smaller plan, and the user agrees to it or not. */
    data object Plan : Smaller
}

/** When the agent stops by itself and says so. */
object Stops {
    /** Work turns in a row that brought nothing. */
    const val EMPTY = 3

    /** Plans the user agreed to on top of the first one. */
    const val CHANGES = 3

    /** Below this share of the replayed futures it is said before the last day. */
    const val HOPELESS = 0.1
    private const val WEEK = 7
    private const val LEAST_MORE = 28L
    private const val STEP = 100_000L

    fun reason(
        goal: Goal,
        r: Reading?,
        today: LocalDate,
    ): StopReason? {
        val due = goal.due ?: r?.until?.takeIf { goal.meter.kind == MeterKind.SAVING }
        return when {
            r?.verdict == Verdict.DONE -> null
            goal.empty >= EMPTY -> StopReason.EMPTY_TURNS
            goal.plan.version - goal.since >= CHANGES && r?.verdict == Verdict.BEHIND -> StopReason.PLAN_CHANGES
            due != null && due < today -> StopReason.OUT_OF_TIME
            else -> null
        }
    }

    fun hopeless(r: Reading?): Boolean = r != null && r.verdict != Verdict.DONE && r.chance != null && r.chance < HOPELESS

    fun smaller(
        goal: Goal,
        r: Reading?,
        today: LocalDate,
    ): Smaller {
        val need = goal.meter.perWeek
        val due = goal.due ?: r?.until
        val end = r?.ahead?.lastOrNull()?.mid?.toLong()?.let { it / STEP * STEP }
        return when {
            need != null && need > 1 -> Smaller.Days(best(r).coerceIn(1, need - 1))
            goal.meter.kind == MeterKind.SAVING && end != null && r.value != null && r.target != null && end > r.value && end < r.target -> Smaller.Target(end)
            due != null && goal.meter.kind != MeterKind.CATEGORY_LIMIT -> {
                val length = ChronoUnit.DAYS.between(goal.startedOn ?: today, due)
                Smaller.Later(maxOf(due, today).plusDays((length / 2).coerceAtLeast(LEAST_MORE)))
            }
            else -> Smaller.Plan
        }
    }

    /** The most days kept in one full week. */
    fun best(r: Reading?): Int = r?.weeks.orEmpty().filter { it.size == WEEK }.maxOfOrNull { w -> w.count { it.met == true } } ?: 0

    fun nextMonday(today: LocalDate): LocalDate = today.with(TemporalAdjusters.next(DayOfWeek.MONDAY))
}
