package dev.clavent.health

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt

/** ADR-0099: what the phone asks about water right now. It only asks; an amount is written by the user's tap alone. */
sealed interface WaterAsk {
    val dueAt: Long

    /** "Did you drink water with it?" at one of the day's usual times. */
    data class Glass(override val dueAt: Long) : WaterAsk

    /** The evening question on a day that looks short. [usual] stays null until enough days are written. */
    data class Day(
        override val dueAt: Long,
        val glasses: Int,
        val usual: Int?,
        val target: Int,
    ) : WaterAsk
}

/** What has been asked and how it went. [shown] is the question on screen now, by its due time. */
data class WaterMemory(
    val answered: Set<Long> = emptySet(),
    val shown: Long? = null,
    val ignored: Int = 0,
    val restUntil: Long = 0,
)

/** When to ask about water, learned from the user's own records. Pure, so the receiver stays thin. */
object WaterPlan {
    /** Source of what the evening question adds: written late, so it says nothing about when the user drinks. */
    const val DAY_FILL = "day_fill"
    const val EVENING = 21 * 60 + 15
    private const val HOUR = 60
    private const val DAY_MS = 86_400_000L
    const val LEARN_DAYS = 28L
    private const val MIN_DAYS = 3
    private const val MAX_TIMES = 3
    private const val MIN_TIMES = 2
    private const val APART = 2 * HOUR
    private const val NEAR = 45
    private const val LATE = 20
    private const val FIRST = 9 * HOUR
    private const val STEP = 30
    private const val BEFORE_EVENING = 90
    private const val BEFORE_QUIET = 45
    private const val EARLIEST_QUIET = 19 * HOUR
    private const val DEFAULT_GLASSES = 8
    private const val SHORT_BY = 2
    private const val IGNORED_LIMIT = 6
    const val FRESH_MS = HOUR * MINUTE_MS
    const val GLASS_WINDOW_MS = 90 * MINUTE_MS
    const val REST_MS = 7 * DAY_MS
    private val DEFAULTS = listOf(13 * HOUR + 30, 17 * HOUR + 30)

    /** Minute of the evening question: 21:15, or 45 minutes before quiet hours when those begin earlier in the evening. */
    fun evening(quietStart: Int?): Int = quietStart?.takeIf { it >= EARLIEST_QUIET }?.let { minOf(EVENING, it - BEFORE_QUIET) } ?: EVENING

    /**
     * Minutes of [day] to ask at: a little after the times the user wrote water down on at least three of the 28 days
     * before it, two hours apart. The defaults (13:30, 17:30) fill in while less than two are known.
     */
    fun times(
        rows: List<Measurement>,
        day: LocalDate,
        zone: ZoneId,
        evening: Int = EVENING,
    ): List<Int> {
        val last = evening - BEFORE_EVENING
        val past =
            rows.filter { it.source != DAY_FILL }
                .map { Instant.ofEpochMilli(it.takenAt).atZone(zone) }
                .filter { it.toLocalDate() < day && it.toLocalDate() >= day.minusDays(LEARN_DAYS) }
                .map { it.toLocalDate() to it.hour * HOUR + it.minute }
        val found = mutableListOf<Int>()

        fun apart(minute: Int) = found.all { abs(it - minute) >= APART }
        (FIRST..last step STEP)
            .map { centre -> past.filter { abs(it.second - centre) <= NEAR } }
            .filter { near -> near.map { it.first }.distinct().size >= MIN_DAYS }
            .sortedByDescending { near -> near.map { it.first }.distinct().size }
            .forEach { near ->
                val minute = near.map { it.second }.sorted()[near.size / 2] + LATE
                if (found.size < MAX_TIMES && minute <= last && apart(minute)) found += minute
            }
        DEFAULTS.forEach { if (found.size < MIN_TIMES && it <= last && apart(it)) found += it }
        return found.sorted()
    }

    /** The middle day of the last two weeks, in glasses; null under three written days (nothing to claim yet). */
    fun usual(
        rows: List<Measurement>,
        day: LocalDate,
        zone: ZoneId,
    ): Int? {
        val totals =
            rows.groupBy { Instant.ofEpochMilli(it.takenAt).atZone(zone).toLocalDate() }
                .filterKeys { it < day && it >= day.minusDays(2 * DAYS_IN_WEEK) }
                .values.map { d -> d.sumOf { it.reading.v1 } }.sorted()
        return if (totals.size < MIN_DAYS) null else (totals[totals.size / 2] / HealthToday.GLASS_ML).roundToInt()
    }

    /** The question to show at [now], or null. */
    fun showing(
        rows: List<Measurement>,
        memory: WaterMemory,
        goalMl: Double?,
        now: Long,
        zone: ZoneId,
        evening: Int = EVENING,
    ): WaterAsk? {
        val day = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val total = HealthToday.todayTotal(rows, now, zone)
        val late = at(day, evening, zone)
        if (now >= late) {
            val glasses = (total / HealthToday.GLASS_ML).toInt()
            val usual = usual(rows, day, zone)
            val target = usual ?: goalMl?.let { (it / HealthToday.GLASS_ML).toInt() } ?: DEFAULT_GLASSES
            return WaterAsk.Day(late, glasses, usual, target)
                // Whoever reached the goal they set themselves is not asked for more, however much they usually drink.
                .takeIf { late !in memory.answered && target - glasses >= SHORT_BY && (goalMl == null || total < goalMl) }
        }
        if (now < memory.restUntil || (goalMl != null && total >= goalMl)) return null
        return times(rows, day, zone, evening).map { at(day, it, zone) }
            .lastOrNull { now >= it && now < it + GLASS_WINDOW_MS }
            ?.takeIf { due -> due !in memory.answered && rows.none { it.takenAt in (due - FRESH_MS)..now } }
            ?.let(WaterAsk::Glass)
    }

    /** The next moment the answer of [showing] can change: a question's start or end, today or tomorrow. */
    fun nextWake(
        rows: List<Measurement>,
        now: Long,
        zone: ZoneId,
        evening: Int = EVENING,
    ): Long {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return listOf(today, today.plusDays(1)).flatMap { day ->
            times(rows, day, zone, evening).map { at(day, it, zone) }.flatMap { listOf(it, it + GLASS_WINDOW_MS) } +
                at(day, evening, zone) + at(day.plusDays(1), 0, zone)
        }.filter { it > now }.min()
    }

    /**
     * Closes the question that was on screen when [next] takes its place. Water written meanwhile or an answer clears
     * the count; six questions left alone in a row (about two days) silence the daytime ones for a week.
     */
    fun settle(
        memory: WaterMemory,
        rows: List<Measurement>,
        next: WaterAsk?,
        now: Long,
    ): WaterMemory {
        val was = memory.shown
        val kept = memory.copy(shown = next?.dueAt, answered = memory.answered.filter { it > now - 2 * DAY_MS }.toSet())
        if (was == null || was == next?.dueAt) return kept
        if (was in memory.answered || rows.any { it.takenAt >= was - FRESH_MS }) return kept.copy(ignored = 0)
        val ignored = memory.ignored + 1
        return if (ignored < IGNORED_LIMIT) kept.copy(ignored = ignored) else kept.copy(ignored = 0, restUntil = now + REST_MS)
    }

    private fun at(
        day: LocalDate,
        minute: Int,
        zone: ZoneId,
    ): Long = day.atTime(minute / HOUR, minute % HOUR).atZone(zone).toInstant().toEpochMilli()

    private const val DAYS_IN_WEEK = 7L
}
