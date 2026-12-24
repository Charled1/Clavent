package dev.clavent.futures

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sqrt

/** An average and the range it may truly lie in. */
data class Spread(
    val trades: Int,
    val avg: Double,
    /** How far the average may be off, one standard error. */
    val error: Double,
) {
    fun low(z: Double): Double = avg - z * error

    fun high(z: Double): Double = avg + z * error

    companion object {
        const val MIN_TRADES = 5

        /** Null while there are too few results to say anything about their spread. */
        fun of(rs: List<Double>): Spread? {
            if (rs.size < MIN_TRADES || rs.any { !it.isFinite() }) return null
            return Spread(rs.size, rs.average(), deviation(rs) / sqrt(rs.size.toDouble()))
        }

        internal fun deviation(rs: List<Double>): Double {
            val mean = rs.average()
            return sqrt(rs.sumOf { (it - mean) * (it - mean) } / max(1, rs.size - 1))
        }
    }
}

/**
 * What chance alone can do, for the screens (ADR-0103). What the app itself decides on is stricter and lives in [Evidence]
 * and [StrategyJudge].
 */
object Luck {
    private const val SURE = 0.95

    /** The share of a standard normal spread that lies below [z] (Abramowitz and Stegun 26.2.17). */
    fun below(z: Double): Double {
        val t = 1 / (1 + 0.2316419 * abs(z))
        val tail =
            exp(-z * z / 2) / 2.5066282746 * t *
                (0.31938153 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))))
        return if (z < 0) tail else 1 - tail
    }

    /** How many errors a range needs on each side to hold the true average with this [sureness] (0..1). */
    fun width(sureness: Double): Double = Evidence.quantile(0.5 + sureness / 2)

    /** How likely the best of [tries] worthless ideas looks at least this good. */
    fun chance(
        spread: Spread,
        tries: Int,
    ): Double = if (spread.error <= 0) (if (spread.avg > 0) 0.0 else 1.0) else 1 - below(spread.avg / spread.error).pow(tries)

    /** The running total the best of [tries] worthless ideas stays under in 95 of 100 cases after [n] trades. */
    fun edge(
        rs: List<Double>,
        n: Int,
        tries: Int,
    ): Double = bar(tries) * Spread.deviation(rs) * sqrt(n.toDouble())

    /** How many trades this average needs before luck no longer explains it; null when it gains next to nothing. */
    fun needed(
        rs: List<Double>,
        tries: Int,
    ): Int? {
        val avg = rs.average()
        return if (avg <= 0.03) null else ceil((bar(tries) * Spread.deviation(rs) / avg).pow(2)).toInt()
    }

    private fun bar(tries: Int): Double = Evidence.quantile(SURE.pow(1.0 / max(1, tries)))

    /** How sure it is that [after] is better than [before]; null while either has too few trades. */
    fun better(
        before: List<Double>,
        after: List<Double>,
    ): Double? {
        val a = Spread.of(before) ?: return null
        val b = Spread.of(after) ?: return null
        val error = sqrt(a.error * a.error + b.error * b.error)
        return if (error <= 0) null else below((b.avg - a.avg) / error)
    }

    /**
     * How often an account without any edge falls [fallPct] below its highest point within [trades] trades of [riskPct]
     * each: 42 of 100 gain one and a half times the risk, the rest lose it with costs, which adds up to nothing.
     */
    fun ruin(
        riskPct: Double,
        fallPct: Double,
        trades: Int = 200,
        runs: Int = 3_000,
    ): Double {
        if (riskPct <= 0) return 0.0
        val random = java.util.Random(55)
        var hit = 0
        repeat(runs) {
            var now = 1.0
            var top = 1.0
            for (i in 0 until trades) {
                now *= 1 + riskPct / 100 * if (random.nextDouble() < 0.42) 1.5 else -1.1
                top = max(top, now)
                if (now < top * (1 - fallPct / 100)) {
                    hit++
                    break
                }
            }
        }
        return hit.toDouble() / runs
    }
}
