package dev.clavent.goals

import dev.clavent.signal.DayValue
import dev.clavent.signal.ForecastDay
import dev.clavent.signal.Stats
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.pow
import kotlin.random.Random

enum class Verdict { DONE, ON_TRACK, BEHIND, UNKNOWN }

/** Why nothing can be said. */
enum class Unknown {
    /** The days have no record. */
    NO_RECORD,

    /** Too few days yet. */
    TOO_EARLY,

    /** What the goal was linked to is gone, or switched off. */
    NO_SOURCE,

    /** The records only show that it is planned. */
    PLAN_ONLY,
}

/** [met] is null on a day without a record: neither kept nor missed. */
data class DayMark(
    val day: LocalDate,
    val met: Boolean?,
)

/** What the records say about one goal now. Nothing here is stored, and nothing in it comes from the model. */
data class Reading(
    val verdict: Verdict,
    val unknown: Unknown? = null,
    val value: Double? = null,
    val target: Double? = null,
    val past: List<DayValue> = emptyList(),
    val ahead: List<ForecastDay> = emptyList(),
    /** Share of the replayed futures that make it. */
    val chance: Double? = null,
    val days: List<DayMark> = emptyList(),
    val planned: List<LocalDate> = emptyList(),
    /** Where the forecast ends: the due day, or the end of the budget's stretch. */
    val until: LocalDate? = null,
    val lastRecord: LocalDate? = null,
) {
    /** Full weeks since the start, days without a record left out of [DayMark.met]. */
    val weeks: List<List<DayMark>> get() = days.chunked(WEEK)

    private companion object {
        const val WEEK = 7
    }
}

/** Kuruş, as the budget screens show it. [history]: end of each day, oldest first, without today. */
data class SavingNow(
    val saved: Long,
    val target: Long,
    val due: LocalDate?,
    val history: List<DayValue>,
)

/** [start] is the first day of the budget's stretch and [next] the first day of the one after it. */
data class CategoryNow(
    val spent: Long,
    val limit: Long?,
    val start: LocalDate,
    val next: LocalDate,
    /** What went out on each past day, days without spending included as zero. */
    val perDay: List<DayValue>,
)

/** [least]: the user's own daily goal in Health; [adds]: the number still grows today. */
data class DayRecords(
    val least: Double?,
    val totals: Map<LocalDate, Double>,
    val adds: Boolean,
)

/** The areas' own records, read only. Null: the record is not there, or the area may not be read. */
interface GoalSources {
    suspend fun saving(id: Long): SavingNow?

    suspend fun category(name: String): CategoryNow?

    suspend fun days(
        metric: String,
        from: LocalDate,
    ): DayRecords?

    suspend fun left(what: String): Int?

    suspend fun planned(words: String): List<LocalDate>?

    suspend fun matches(team: String): List<LocalDate>?
}

class Meters(private val sources: GoalSources) {
    suspend fun read(
        goal: Goal,
        today: LocalDate,
    ): Reading =
        when (goal.meter.kind) {
            MeterKind.SAVING -> saving(goal, today)
            MeterKind.CATEGORY_LIMIT -> category(goal, today)
            MeterKind.DAYS_PER_WEEK -> sources.days(goal.meter.source, start(goal, today))?.let { week(goal, today, it) } ?: gone()
            MeterKind.STEPS_DONE -> steps(goal, today)
            MeterKind.PHONE_LEFT -> left(goal, today)
            MeterKind.CALENDAR -> planned(sources.planned(goal.meter.source))
            MeterKind.SPORTS -> planned(sources.matches(goal.meter.source))
            MeterKind.USER_WORD -> word(goal, today)
        }

    private fun gone() = Reading(Verdict.UNKNOWN, Unknown.NO_SOURCE)

    private fun planned(days: List<LocalDate>?): Reading =
        if (days == null) gone() else Reading(Verdict.UNKNOWN, Unknown.PLAN_ONLY, planned = days)

    private fun start(
        goal: Goal,
        today: LocalDate,
    ) = goal.startedOn ?: today

    private suspend fun saving(
        goal: Goal,
        today: LocalDate,
    ): Reading {
        val now = goal.meter.source.toLongOrNull()?.let { sources.saving(it) } ?: return gone()
        val due = now.due ?: goal.due
        val value = now.saved.toDouble()
        val target = now.target.toDouble()
        val forecast = due?.takeIf { it > today }?.let { Ahead.of(value, changes(now.history, today, value), today, it) }
        val base =
            Reading(
                Verdict.UNKNOWN,
                Unknown.TOO_EARLY,
                value,
                target,
                now.history + DayValue(today, value),
                // Money put aside can run out, but there is no less than none of it.
                forecast?.days.orEmpty().map { it.copy(low = it.low.coerceAtLeast(0.0), mid = it.mid.coerceAtLeast(0.0), high = it.high.coerceAtLeast(0.0)) },
                forecast?.share { it >= target },
                until = due,
                lastRecord = now.history.lastOrNull()?.day,
            )
        val before = now.history.lastOrNull { it.day <= today.minusDays(MONTH) }?.value
        return when {
            value >= target -> base.of(Verdict.DONE)
            due != null && due < today -> base.of(Verdict.BEHIND)
            base.chance != null -> base.of(if (base.chance >= EVEN) Verdict.ON_TRACK else Verdict.BEHIND)
            due == null && before != null -> base.of(if (value > before) Verdict.ON_TRACK else Verdict.BEHIND)
            else -> base
        }
    }

    private suspend fun category(
        goal: Goal,
        today: LocalDate,
    ): Reading {
        val now = sources.category(goal.meter.source) ?: return gone()
        val limit = now.limit?.toDouble() ?: return gone()
        val value = now.spent.toDouble()
        val end = now.next.minusDays(1)
        val forecast = end.takeIf { it > today }?.let { Ahead.of(value, now.perDay.filter { d -> d.day < today }.map { d -> d.value }, today, it) }
        var sum = 0.0
        val past = now.perDay.filter { it.day in now.start..today }.map { DayValue(it.day, (sum + it.value).also { s -> sum = s }) }
        val base =
            Reading(
                Verdict.ON_TRACK,
                null,
                value,
                limit,
                past,
                forecast?.days.orEmpty(),
                forecast?.share { it <= limit },
                until = end,
                lastRecord = now.perDay.lastOrNull { it.value > 0 }?.day,
            )
        return when {
            value > limit -> base.of(Verdict.BEHIND)
            goal.due != null && goal.due < today -> base.of(Verdict.DONE)
            base.chance != null && base.chance < EVEN -> base.of(Verdict.BEHIND)
            else -> base
        }
    }

    /** Seven days that end yesterday; today counts only once it is already met. A day without a record may still go either way. */
    private fun week(
        goal: Goal,
        today: LocalDate,
        records: DayRecords,
    ): Reading {
        val least = records.least ?: return gone()
        val need = goal.meter.perWeek ?: return gone()
        val from = start(goal, today)

        fun met(d: LocalDate) = records.totals[d]?.let { it >= least }
        val todayMet = met(today) == true
        val last = if (todayMet || (!records.adds && met(today) != null)) today else today.minusDays(1)
        val marks = generateSequence(from) { it.plusDays(1) }.takeWhile { it <= last }.map { DayMark(it, met(it)) }.toList()
        val window = marks.takeLast(WEEK)
        val hits = window.count { it.met == true }
        val open = window.count { it.met == null } + (WEEK - window.size)
        val known = marks.mapNotNull { it.met }
        val chance = if (known.size < MIN_DAYS) null else atLeast(need, WEEK, known.takeLast(MONTH.toInt()).let { l -> l.count { it }.toDouble() / l.size })
        val base =
            Reading(
                Verdict.UNKNOWN,
                if (marks.size < WEEK) Unknown.TOO_EARLY else Unknown.NO_RECORD,
                hits.toDouble(),
                need.toDouble(),
                chance = chance,
                days = marks,
                until = goal.due,
                lastRecord = records.totals.keys.filter { it <= today }.maxOrNull(),
            )
        val over = goal.due != null && goal.due < today
        return when {
            hits >= need -> base.of(if (over) Verdict.DONE else Verdict.ON_TRACK)
            hits + open < need -> base.of(Verdict.BEHIND)
            else -> base
        }
    }

    private fun steps(
        goal: Goal,
        today: LocalDate,
    ): Reading {
        // A look is no result, so it is not counted among the finished steps.
        val all = goal.plan.steps.filter { it.every == null && !it.look }
        if (all.isEmpty()) return gone()
        val done = all.count { it.done }
        val base =
            Reading(
                Verdict.ON_TRACK,
                null,
                done.toDouble(),
                all.size.toDouble(),
                until = goal.due,
                lastRecord = all.mapNotNull { it.doneOn }.maxOrNull(),
            )
        val late = all.any { it.overdue(today) } || goal.due != null && goal.due < today
        return when {
            done == all.size -> base.of(Verdict.DONE)
            late -> base.of(Verdict.BEHIND)
            else -> base
        }
    }

    private suspend fun left(
        goal: Goal,
        today: LocalDate,
    ): Reading {
        val now = sources.left(goal.meter.source)?.toDouble() ?: return gone()
        val target = goal.meter.wish ?: 0.0
        val counts = goal.counted.filter { it.day < today }
        val due = goal.due
        val forecast = due?.takeIf { it > today }?.let { Ahead.of(now, changes(counts, today, now), today, it, floor = 0.0) }
        val base =
            Reading(
                Verdict.UNKNOWN,
                Unknown.TOO_EARLY,
                now,
                target,
                counts + DayValue(today, now),
                forecast?.days.orEmpty(),
                forecast?.share { it <= target },
                until = due,
                lastRecord = today,
            )
        val first = counts.firstOrNull()?.value
        return when {
            now <= target -> base.of(Verdict.DONE)
            due != null && due < today -> base.of(Verdict.BEHIND)
            base.chance != null -> base.of(if (base.chance >= EVEN) Verdict.ON_TRACK else Verdict.BEHIND)
            due == null && first != null && counts.size >= MIN_DAYS -> base.of(if (now < first) Verdict.ON_TRACK else Verdict.BEHIND)
            else -> base
        }
    }

    private fun word(
        goal: Goal,
        today: LocalDate,
    ): Reading {
        if (goal.meter.perWeek != null) {
            return week(goal, today, DayRecords(1.0, goal.said.associate { it.day to if (it.yes) 1.0 else 0.0 }, adds = false))
        }
        val last = goal.said.maxByOrNull { it.day }
        val base = Reading(Verdict.UNKNOWN, Unknown.NO_RECORD, until = goal.due, lastRecord = last?.day)
        return when {
            last?.yes == true -> base.of(Verdict.DONE)
            goal.due != null && goal.due < today -> base.of(Verdict.BEHIND)
            else -> base
        }
    }

    private fun Reading.of(v: Verdict) = copy(verdict = v, unknown = null)

    /** Day-to-day changes; a gap between two counts is spread over its days, because the end value is known and the path is not. */
    private fun changes(
        history: List<DayValue>,
        today: LocalDate,
        now: Double,
    ): List<Double> =
        (history + DayValue(today, now)).zipWithNext().flatMap { (a, b) ->
            val days = ChronoUnit.DAYS.between(a.day, b.day).toInt().coerceAtLeast(1)
            List(days) { (b.value - a.value) / days }
        }

    companion object {
        const val WEEK = 7
        const val MIN_DAYS = 14
        private const val MONTH = 28L
        private const val EVEN = 0.5

        /** The chance of at least [need] good days in [n] when each is good with [p]. */
        internal fun atLeast(
            need: Int,
            n: Int,
            p: Double,
        ): Double =
            (need..n).sumOf { k ->
                var ways = 1.0
                for (i in 1..k) ways = ways * (n - k + i) / i
                ways * p.pow(k) * (1 - p).pow(n - k)
            }
    }
}

/** What may still happen, from the goal's own past: stretches of it are replayed in random order (a block bootstrap). */
class Ahead private constructor(
    val days: List<ForecastDay>,
    private val ends: List<Double>,
) {
    fun share(makes: (Double) -> Boolean): Double = ends.count(makes).toDouble() / ends.size

    companion object {
        private const val RUNS = 1_000
        private const val LOW = 0.1
        private const val HIGH = 0.9
        private const val POINTS = 40
        private const val FAR = 1_100L

        /** A month in one piece, so the pay and the rent of a month stay together. */
        private const val BLOCK = 30

        /** Null with less than two weeks of days. No path goes under [floor]. */
        fun of(
            now: Double,
            changes: List<Double>,
            today: LocalDate,
            until: LocalDate,
            floor: Double? = null,
        ): Ahead? {
            val length = ChronoUnit.DAYS.between(today, until).coerceAtMost(FAR).toInt()
            if (changes.size < Meters.MIN_DAYS || length < 1) return null
            val random = Random(Stats.SEED)
            val block = minOf(BLOCK, (changes.size + 1) / 2)
            val shown = (1..length).filter { it == length || it % ((length + POINTS - 1) / POINTS) == 0 }
            val at = shown.withIndex().associate { it.value to it.index }
            val seen = List(shown.size) { DoubleArray(RUNS) }
            repeat(RUNS) { run ->
                var v = now
                var from = 0
                for (i in 0 until length) {
                    if (i % block == 0) from = random.nextInt(changes.size)
                    v += changes[(from + i % block) % changes.size]
                    if (floor != null) v = v.coerceAtLeast(floor)
                    at[i + 1]?.let { seen[it][run] = v }
                }
            }
            val days =
                shown.mapIndexed { i, d ->
                    val sorted = seen[i].asList()
                    ForecastDay(today.plusDays(d.toLong()), Stats.quantile(sorted, LOW), Stats.median(sorted), Stats.quantile(sorted, HIGH))
                }
            return Ahead(days, seen.last().asList())
        }
    }
}
