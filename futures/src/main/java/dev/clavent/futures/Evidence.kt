package dev.clavent.futures

import dev.clavent.futures.Stats.distinctDecisions
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sqrt

/**
 * When a row of results may change something (ADR-0103). Results are looked at only when 30, 60 and 120 of them are in,
 * and the whole range of the average has to lie on one side of zero. Looking after every trade, or taking the higher of
 * two averages, calls luck a finding about every second time; here one try is wrong in fewer than one of twenty cases,
 * all looks together, and several tries at the same thing share that one chance.
 */
object Evidence {
    val LOOKS = listOf(30, 60, 120)
    private const val ERROR = 0.05

    /** Trades of one day move together; fewer days than this say nothing about the next one. */
    private const val MIN_DAYS = 5

    /** The average with the range it truly lies in. [high] below zero loses, [low] above zero gains. */
    data class Range(
        val trades: Int,
        val avg: Double,
        val low: Double,
        val high: Double,
    )

    private class Mean(
        val avg: Double,
        val error: Double,
    )

    /** Whether [positions] gain or lose, decided at the first look that is clear; null while none is. */
    fun of(positions: List<Position>): Range? {
        val rows = settled(positions)
        return LOOKS.filter { it <= rows.size }.firstNotNullOfOrNull { look ->
            range(mean(rows.take(look)), look).takeIf { it.low > 0.0 || it.high < 0.0 }
        }
    }

    /** The range at the newest look, clear or not; null before the first one. */
    fun atLook(positions: List<Position>): Range? {
        val rows = settled(positions)
        val look = LOOKS.lastOrNull { it <= rows.size } ?: return null
        return range(mean(rows.take(look)), look)
    }

    /** The next count that is looked at, or null after the last. */
    fun nextLook(trades: Int): Int? = LOOKS.firstOrNull { it > trades }

    /** How much more [experiment] made than [normal]: both sides are looked at with the same count. */
    internal fun difference(
        experiment: List<Position>,
        normal: List<Position>,
        look: Int,
        tries: Int,
    ): Range {
        val mine = mean(settled(experiment).take(look))
        val other = mean(settled(normal).take(look))
        val both = Mean(mine.avg - other.avg, sqrt(mine.error * mine.error + other.error * other.error))
        return range(both, look, tries)
    }

    /** In the order they closed, so that what an earlier look saw never changes. */
    internal fun settled(positions: List<Position>): List<Position> =
        positions.filter { it.hasReviewableOutcome() }
            .sortedWith(compareBy<Position> { it.closedAt }.thenBy { it.openedAt }.thenBy { it.id }).distinctDecisions()

    private fun range(
        mean: Mean,
        look: Int,
        tries: Int = 1,
    ): Range {
        val z = quantile(1 - ERROR / 2 / LOOKS.size / max(1, tries))
        val width = z * (1 + (z * z + 1) / (4.0 * (look - 1))) * mean.error
        return Range(look, mean.avg, mean.avg - width, mean.avg + width)
    }

    private fun mean(rows: List<Position>): Mean {
        val rs = rows.map { it.r!! }
        val avg = rs.average()
        val n = rs.size
        val single = rs.sumOf { (it - avg) * (it - avg) } / (n - 1) / n
        val days = rows.groupBy { TradingDay.dayOf(it.openedAt) }.values
        if (days.size < MIN_DAYS) return Mean(avg, Double.POSITIVE_INFINITY)
        val together = days.sumOf { day -> day.sumOf { it.r!! - avg }.let { it * it } } * days.size / (days.size - 1) / n / n
        return Mean(avg, sqrt(max(single, together)))
    }

    /** The standard normal value [p] of all values lie below (Abramowitz and Stegun 26.2.23, off by less than 0.001). */
    internal fun quantile(p: Double): Double {
        require(p > 0 && p < 1)
        val t = sqrt(-2 * ln(if (p < 0.5) p else 1 - p))
        val z = t - (2.515517 + 0.802853 * t + 0.010328 * t * t) / (1 + 1.432788 * t + 0.189269 * t * t + 0.001308 * t * t * t)
        return if (abs(p - 0.5) < 1e-12) {
            0.0
        } else if (p < 0.5) {
            -z
        } else {
            z
        }
    }
}

/** One threshold tried on virtual trades against the normal ones of the same setup, time and way of leaving. */
data class Trial(
    val key: RuleKey,
    val value: Double,
    val setup: String?,
    val experiment: List<Position>,
    val normal: List<Position>,
    val verdict: Verdict,
)

object Trials {
    /**
     * All trials among [positions], one portfolio of one account. [since] is when a threshold last changed: older trades
     * measured themselves against another value. Each value and setup tried for the same threshold is one more chance for
     * luck, so all of them share one threshold's chance to be wrong.
     */
    fun of(
        positions: List<Position>,
        since: (RuleKey) -> Long,
    ): List<Trial> {
        val trials =
            positions.filter { it.kind == Kind.EXPERIMENT && it.experiment != null && it.openedAt >= since(it.experiment.key) }
                .filter { measurable(it.experiment!!.key) }
                .groupBy { Triple(it.experiment!!.key, it.experiment.value, it.setup) }
        val tries = trials.keys.groupingBy { it.first }.eachCount()
        val paper = positions.filter { it.kind == Kind.PAPER && it.experiment == null && !it.ruleBlocked && it.hasReviewableOutcome() }
        return trials.map { (id, trades) ->
            val (key, value, setup) = id
            val from = trades.minOf { it.openedAt }
            val to = trades.maxOf { it.openedAt }
            // A trade run by a plan and one waiting for its first stop or target end differently whatever the threshold.
            val planned = trades.count { it.management != null } * 2 >= trades.size
            val mine = Evidence.settled(trades.filter { (it.management != null) == planned })
            val normal =
                Evidence.settled(
                    paper.filter { it.setup == setup && it.openedAt in from..to && (it.management != null) == planned },
                )
            Trial(key, value, setup, mine, normal, Stats.experimentVerdict(mine, normal, tries.getValue(key)))
        }
    }

    /** Results are counted per unit of risk, so a trade with twice the risk looks the same: nothing to learn from it. */
    fun measurable(key: RuleKey): Boolean = key != RuleKey.R6
}
