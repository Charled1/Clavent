package dev.clavent.health

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * What a trial may change (ADR-0113): this closed list and nothing else. A medicine, a dose, a supplement, salt, fasting or
 * anything a doctor ordered has no place to be written in.
 */
enum class TrialTopic(
    val key: String,
    /** A minute of the day, minutes of walking or millilitres. */
    val choices: List<Int>,
    val usual: Int,
    /** The value is a minute of the day. */
    val clock: Boolean = false,
) {
    BEDTIME("bedtime", listOf(22 * 60, 22 * 60 + 30, 23 * 60, 23 * 60 + 30, 0), 23 * 60 + 30, clock = true),
    WALK("evening_walk", listOf(20, 30, 45), 30),
    WATER("water", listOf(1_500, 2_000, 2_500), 2_000),
    COFFEE("coffee", listOf(12 * 60, 14 * 60, 16 * 60, 18 * 60), 14 * 60, clock = true),
}

/** What a trial looks at. [worth]: the least difference that counts; [same]: a difference surely below this is none. */
enum class TrialOutcome(
    val metric: HealthMetric,
    val worth: Double,
    val same: Double,
    /** How much single days usually differ, until the user's own days say it. */
    val spread: Double,
    val lowerIsBetter: Boolean = true,
) {
    PRESSURE(HealthMetric.BLOOD_PRESSURE, 4.0, 6.0, 6.0),
    PULSE(HealthMetric.PULSE, 3.0, 4.0, 4.0),
    SLEEP(HealthMetric.SLEEP, 25.0, 40.0, 45.0, lowerIsBetter = false),
}

data class TrialSetup(
    val topic: TrialTopic = TrialTopic.BEDTIME,
    val value: Int = topic.usual,
    val weeks: Int = 4,
    val outcome: TrialOutcome = TrialOutcome.PRESSURE,
    /** Blood pressure of the evening instead of the morning. */
    val evening: Boolean = false,
) {
    val valid: Boolean get() = value in topic.choices && weeks in WEEKS && (!evening || outcome == TrialOutcome.PRESSURE)

    /** How many days after the changed day its effect is measured. */
    val lag: Long get() = if (topic == TrialTopic.WATER && (evening || outcome == TrialOutcome.PULSE)) 0 else 1

    companion object {
        val WEEKS = listOf(2, 4, 8)
    }
}

enum class TrialEnd { STOPPED, DANGER }

/** One trial: whole weeks with the change and weeks as before, in an order the phone drew. It holds no value. */
data class Trial(
    val setup: TrialSetup,
    /** Per week: true = with the change. */
    val order: List<Boolean>,
    val starts: List<LocalDate>,
    /** The user's answers to "did you do it?". */
    val done: Map<LocalDate, Boolean> = emptyMap(),
    val end: TrialEnd? = null,
    val extended: Boolean = false,
    val seen: Boolean = false,
    /** Weeks off taken so far. */
    val rests: Int = 0,
) {
    val first: LocalDate get() = starts.first()

    /** The last day whose effect is measured. */
    val lastMeasured: LocalDate get() = starts.last().plusDays(WEEK - 1 + setup.lag)

    /** The week [day] lies in; null before, after and while it rests. */
    fun weekOf(day: LocalDate): Int? = starts.indexOfLast { day >= it }.takeIf { it >= 0 && day < starts[it].plusDays(WEEK) }

    fun on(day: LocalDate): Boolean = weekOf(day)?.let { order[it] } == true

    /** 1 for the first day; a resting week is not counted. */
    fun number(day: LocalDate): Int? = weekOf(day)?.let { (it * WEEK + ChronoUnit.DAYS.between(starts[it], day) + 1).toInt() }

    val days: Int get() = starts.size * WEEK.toInt()

    fun running(today: LocalDate): Boolean = end == null && today <= lastMeasured

    fun finished(today: LocalDate): Boolean = end == null && today > lastMeasured

    companion object {
        const val WEEK = 7L

        /** Two weeks of each kind in a row, old and new taking turns, so that a slow drift cannot pass for an effect. */
        fun order(
            weeks: Int,
            coin: () -> Boolean,
        ): List<Boolean> {
            if (weeks < 4) return coin().let { listOf(it, !it) }
            return (0 until weeks / 4).flatMap { coin().let { first -> listOf(first, !first, !first, first) } }
        }
    }
}

enum class TrialVerdict { HELPED, WORSE, SAME, UNSURE }

enum class TrialGap { FEW_DAYS, NOT_DONE, TOO_CLOSE }

/** [diff]: with the change minus as before; the real difference is most likely between [low] and [high]. */
data class TrialResult(
    val verdict: TrialVerdict,
    val before: List<Double>,
    val with: List<Double>,
    val diff: Double = 0.0,
    val low: Double = 0.0,
    val high: Double = 0.0,
    /** Why nothing can be said. */
    val gap: TrialGap? = null,
)

object TrialMath {
    /** Fewer measured days in any one week and nothing is said. */
    const val LEAST_DAYS = 4
    private const val LEAST_DONE = 0.5

    /** Neighbouring days are at least this alike, whatever a few weeks show. */
    private const val LEAST_ALIKE = 0.3
    private const val MOST_ALIKE = 0.8

    /** Few days show less likeness than there is. */
    private const val ALIKE_LIFT = 0.15
    private const val DAYS = 7

    /** How often a day is really measured, for the promise made before the start. */
    private const val KEPT = 0.85

    /** Short trials need a wider margin, or luck looks like an effect more than six times in a hundred. */
    private fun width(weeks: Int): Double =
        when {
            weeks < 4 -> 2.6
            weeks < 8 -> 2.3
            else -> 2.0
        }

    /** How much less a week of days alike says than a week of independent ones. */
    private fun repeated(alike: Double): Double = 1 + 2 * (1 until DAYS).sumOf { (1 - it.toDouble() / DAYS) * alike.pow(it) }

    /** The smallest difference a trial of [weeks] can be expected to see when single days differ by [spread]. */
    fun reach(
        weeks: Int,
        spread: Double,
    ): Double {
        val each = weeks * DAYS / 2.0 * KEPT
        return ceil(width(weeks) * sqrt(spread * spread * repeated(LEAST_ALIKE) * 2 / each))
    }

    /** [weeks]: per week whether it was with the change, and its measured days in order. */
    fun judge(
        weeks: List<Pair<Boolean, List<Double?>>>,
        outcome: TrialOutcome,
        /** The share of the changed days the user said "yes" to; null when never asked. */
        done: Double? = null,
        looked: Int = 1,
    ): TrialResult {
        val before = weeks.filter { !it.first }.flatMap { it.second.filterNotNull() }
        val with = weeks.filter { it.first }.flatMap { it.second.filterNotNull() }
        if (weeks.any { (_, days) -> days.count { it != null } < LEAST_DAYS }) return TrialResult(TrialVerdict.UNSURE, before, with, gap = TrialGap.FEW_DAYS)
        val a = before.average()
        val b = with.average()
        val spread = (before.sumOf { (it - a) * (it - a) } + with.sumOf { (it - b) * (it - b) }) / (before.size + with.size - 2)
        val pairs = weeks.flatMap { (on, days) -> days.filterNotNull().map { it - if (on) b else a }.zipWithNext { x, y -> x * y } }
        val alike = if (spread > 0) (pairs.average() / spread + ALIKE_LIFT).coerceIn(LEAST_ALIKE, MOST_ALIKE) else LEAST_ALIKE
        // A trial that was made longer has been looked at before; it keeps the wider margin.
        val width = if (looked > 1) width(4) else width(weeks.size)
        val half = width * sqrt(spread * repeated(alike) * (1.0 / before.size + 1.0 / with.size))
        val diff = b - a
        val low = diff - half
        val high = diff + half
        val better = if (outcome.lowerIsBetter) -diff else diff
        val sure = low > 0 || high < 0
        val verdict =
            when {
                done != null && done < LEAST_DONE -> TrialVerdict.UNSURE
                sure && better >= outcome.worth -> TrialVerdict.HELPED
                sure && better <= -outcome.worth -> TrialVerdict.WORSE
                maxOf(abs(low), abs(high)) < outcome.same -> TrialVerdict.SAME
                else -> TrialVerdict.UNSURE
            }
        val gap =
            if (verdict != TrialVerdict.UNSURE) {
                null
            } else if (done != null && done < LEAST_DONE) {
                TrialGap.NOT_DONE
            } else {
                TrialGap.TOO_CLOSE
            }
        return TrialResult(verdict, before, with, diff, low, high, gap)
    }
}
