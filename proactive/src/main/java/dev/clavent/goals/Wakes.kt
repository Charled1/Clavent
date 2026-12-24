package dev.clavent.goals

import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.abs

/** The only reasons to think. Without one of them a day passes with no model call at all. */
@Serializable
enum class Wake {
    /** The user answered the goal's question. */
    ANSWER,

    /** One of the agent's own steps is due. */
    STEP,

    /** The records show it falling behind. */
    LAG,

    /** The weekly look at the whole plan. */
    REVIEW,
}

@Serializable
enum class TurnState { OPEN, USEFUL, EMPTY, FAILED }

/** One work turn. It is written before the work is queued, so a turn that was lost still counts as spent. */
@Serializable
data class Turn(
    val id: String,
    val goal: String,
    val at: Long,
    val wake: Wake,
    val state: TurnState = TurnState.OPEN,
    /** The meter's number when it began; what the turn is worth is read from the records afterwards. */
    val before: Double? = null,
    /** Steps a checked result finished in it. */
    val steps: List<Int> = emptyList(),
    /** It really looked at something a repeating step asks for. */
    val looked: Boolean = false,
    val asked: Boolean = false,
    val seconds: Int = 0,
    val tokens: Long = 0,
)

/** [perDay] and [perGoal] are the user's; the rest is fixed. */
data class TurnLimits(
    val perDay: Int = PER_DAY,
    val perGoal: Int = PER_GOAL,
) {
    companion object {
        const val PER_DAY = 3
        const val PER_GOAL = 1
        val DAY_RANGE = 0..6
        val GOAL_RANGE = 1..3
        const val GAP_MS = 2 * 3_600_000L
        const val MINUTES = 10
        const val CALLS = 40
    }
}

object Wakes {
    private const val LAG_DAYS = 7L

    /** Days a clock may be wrong ahead before its turns stop counting against today. */
    private const val AHEAD = 2L
    private const val WEEK = 7L
    private const val TWO = 2

    private fun day(
        at: Long,
        zone: ZoneId,
    ): LocalDate = Instant.ofEpochMilli(at).atZone(zone).toLocalDate()

    /** Turns that count for [today]; one dated just ahead, by a clock that was set back, counts too. */
    fun spent(
        turns: List<Turn>,
        today: LocalDate,
        zone: ZoneId,
    ): List<Turn> = turns.filter { day(it.at, zone) in today..today.plusDays(AHEAD) }

    fun left(
        turns: List<Turn>,
        today: LocalDate,
        zone: ZoneId,
        limits: TurnLimits,
    ): Int = (limits.perDay - spent(turns, today, zone).size).coerceAtLeast(0)

    /** Twice the usual week, once two full weeks were measured; until then the turns alone are the limit. */
    fun weekFull(
        turns: List<Turn>,
        today: LocalDate,
        zone: ZoneId,
    ): Boolean {
        val first = turns.minOfOrNull { it.at }?.let { day(it, zone) } ?: return false
        val byWeek = turns.filter { it.tokens > 0 }.groupBy { ChronoUnit.DAYS.between(first, day(it.at, zone)) / WEEK }.mapValues { (_, l) -> l.sumOf { it.tokens } }
        val current = ChronoUnit.DAYS.between(first, today) / WEEK
        val whole = byWeek.filterKeys { it < current }.values.sorted()
        if (whole.size < TWO) return false
        val middle = whole[whole.size / TWO]
        return (byWeek[current] ?: 0) >= middle * TWO
    }

    /** The one goal to work on now, and why; null most of the time. */
    fun next(
        doc: GoalDoc,
        readings: Map<String, Reading>,
        now: Long,
        zone: ZoneId,
        limits: TurnLimits,
    ): Pair<Goal, Wake>? {
        val today = day(now, zone)
        val spent = spent(doc.turns, today, zone)
        if (spent.size >= limits.perDay || weekFull(doc.turns, today, zone)) return null
        if (doc.turns.any { it.state == TurnState.OPEN || abs(now - it.at) < TurnLimits.GAP_MS }) return null
        return doc.goals.filter { it.state == GoalState.ACTIVE }
            .mapNotNull { g ->
                val own = spent.filter { it.goal == g.id }
                val wake = reason(g, readings[g.id], today) ?: return@mapNotNull null
                // The user's answer is worth one turn more than the goal's own share, once a day.
                val room = if (wake == Wake.ANSWER && own.none { it.wake == Wake.ANSWER }) limits.perGoal + 1 else limits.perGoal
                (g to wake).takeIf { own.size < room }
            }
            .minWithOrNull(compareBy({ it.second }, { (g, _) -> doc.turns.filter { it.goal == g.id }.maxOfOrNull { it.at } ?: 0L }, { it.first.createdAt }))
    }

    fun reason(
        goal: Goal,
        r: Reading?,
        today: LocalDate,
    ): Wake? {
        val seen = goal.lagSeenOn
        return when {
            goal.reply != null -> Wake.ANSWER
            due(goal, today) != null -> Wake.STEP
            goal.question == null && r?.verdict == Verdict.BEHIND && (seen == null || seen.plusDays(LAG_DAYS) <= today) -> Wake.LAG
            (goal.reviewedOn ?: goal.startedOn)?.plusDays(maxOf(goal.plan.every, Plan.WEEK).toLong())?.let { it <= today } == true -> Wake.REVIEW
            else -> null
        }
    }

    /** The agent's step whose day has come, unless the open question is about it. Steps without a day follow one another, so only the first open one is due. */
    fun due(
        goal: Goal,
        today: LocalDate,
    ): Step? {
        val mine = goal.plan.steps.filter { it.who == Who.AGENT && !it.done && it.id != goal.question?.step }
        val dated = mine.filter { s -> dueOn(s)?.let { it <= today } == true }.minByOrNull { dueOn(it)!! }
        return dated ?: mine.firstOrNull { it.day == null && (it.every == null || it.doneOn == null) }
    }

    private fun dueOn(s: Step): LocalDate? {
        val every = s.every
        val last = s.doneOn
        return if (every != null && last != null) maxOf(last.plusDays(every.toLong()), s.day ?: LocalDate.MIN) else s.day
    }
}
