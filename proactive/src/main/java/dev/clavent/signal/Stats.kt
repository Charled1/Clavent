package dev.clavent.signal

import java.time.DayOfWeek
import java.time.LocalDate
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atanh
import kotlin.math.exp
import kotlin.math.sqrt
import kotlin.random.Random

/** One number a day under [key]. [adds]: the number grows until midnight (steps, spending), so an unfinished day is not low. */
data class DaySeries(
    val key: String,
    val values: Map<LocalDate, Double>,
    val adds: Boolean = false,
) {
    fun with(
        day: LocalDate,
        value: Double,
    ) = copy(values = values + (day to value))

    fun before(day: LocalDate): List<Pair<LocalDate, Double>> =
        values.entries.filter { it.key < day }.sortedBy { it.key }.map { it.key to it.value }
}

object Days {
    fun weekend(d: LocalDate): Boolean = d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY
}

/** The tests behind the signals. Every random draw is seeded: the same records always give the same answer. */
object Stats {
    /** Linear-interpolated quantile of [q] in 0..1. */
    fun quantile(
        values: List<Double>,
        q: Double,
    ): Double {
        val s = values.sorted()
        val at = q * (s.size - 1)
        val i = at.toInt().coerceAtMost(s.size - 1)
        val next = s[(i + 1).coerceAtMost(s.size - 1)]
        return s[i] + (next - s[i]) * (at - i)
    }

    fun median(values: List<Double>): Double = quantile(values, 0.5)

    /** Spearman's rank correlation; 0 when one side never changes. */
    fun rankCorrelation(
        x: List<Double>,
        y: List<Double>,
    ): Double = pearson(ranks(x), ranks(y))

    private fun ranks(v: List<Double>): DoubleArray {
        val order = v.indices.sortedBy { v[it] }
        val out = DoubleArray(v.size)
        var i = 0
        while (i < order.size) {
            var j = i
            while (j + 1 < order.size && v[order[j + 1]] == v[order[i]]) j++
            for (k in i..j) out[order[k]] = (i + j) / 2.0
            i = j + 1
        }
        return out
    }

    private fun pearson(
        x: DoubleArray,
        y: DoubleArray,
    ): Double {
        val mx = x.average()
        val my = y.average()
        var xy = 0.0
        var xx = 0.0
        var yy = 0.0
        for (i in x.indices) {
            val a = x[i] - mx
            val b = y[i] - my
            xy += a * b
            xx += a * a
            yy += b * b
        }
        return if (xx == 0.0 || yy == 0.0) 0.0 else xy / sqrt(xx * yy)
    }

    /**
     * How often shuffled days differ as much as [recent] and [before] do (two-sided). Like days stay together: a weekend
     * is only swapped with a weekend.
     */
    fun shuffleP(
        before: List<Pair<LocalDate, Double>>,
        recent: List<Pair<LocalDate, Double>>,
    ): Double {
        val all = before + recent
        val strata = all.indices.groupBy { Days.weekend(all[it].first) }.values.map { it.toIntArray() }
        val values = DoubleArray(all.size) { all[it].second }
        val real = abs(gap(values, before.size))
        val random = Random(SEED)
        var asLarge = 0
        repeat(ROUNDS) {
            for (s in strata) shuffleAt(values, s, random)
            if (abs(gap(values, before.size)) >= real - EPS) asLarge++
        }
        return (asLarge + 1.0) / (ROUNDS + 1.0)
    }

    private fun gap(
        v: DoubleArray,
        split: Int,
    ): Double {
        var a = 0.0
        var b = 0.0
        for (i in v.indices) if (i < split) a += v[i] else b += v[i]
        return b / (v.size - split) - a / split
    }

    private fun shuffleAt(
        v: DoubleArray,
        at: IntArray,
        random: Random,
    ) {
        for (i in at.lastIndex downTo 1) {
            val j = random.nextInt(i + 1)
            val t = v[at[i]]
            v[at[i]] = v[at[j]]
            v[at[j]] = t
        }
    }

    /**
     * Chance of a rank correlation this strong without a link. Neighbouring days resemble each other, so [x] and [y] hold
     * fewer independent days than they have (Bartlett); counting them all would call shared drift a discovery.
     */
    fun linkP(
        x: List<Double>,
        y: List<Double>,
    ): Double {
        val rho = rankCorrelation(x, y)
        var memory = 0.0
        for (lag in 1..MEMORY_DAYS) {
            memory += (1 - lag.toDouble() / x.size) * (memoryOf(x, lag) * memoryOf(y, lag)).coerceAtLeast(0.0)
        }
        val days = x.size / (1 + 2 * memory)
        if (days <= MIN_FREE_DAYS) return 1.0
        // Fisher's transform: near normal even for a few dozen days (1.06 is its correction for ranks).
        val z = abs(atanh(rho.coerceIn(-ALMOST_ONE, ALMOST_ONE))) * sqrt((days - MIN_FREE_DAYS) / RANK_VARIANCE)
        return twoSided(z)
    }

    /** How much a day still resembles the one [lag] days before it; short series understate this, hence the correction. */
    internal fun memoryOf(
        v: List<Double>,
        lag: Int,
    ): Double {
        val r = rankCorrelation(v.dropLast(lag), v.drop(lag))
        return (r + (1 + 3 * r) / v.size).coerceIn(-1.0, 1.0)
    }

    /** Two-sided tail of the bell curve (Abramowitz and Stegun 26.2.17, error under 1e-7). */
    private fun twoSided(z: Double): Double {
        val t = 1 / (1 + 0.2316419 * z)
        val poly = t * (0.319381530 + t * (-0.356563782 + t * (1.781477937 + t * (-1.821255978 + t * 1.330274429))))
        return (2 * exp(-z * z / 2) / sqrt(2 * PI) * poly).coerceIn(0.0, 1.0)
    }

    /** Benjamini–Hochberg: which of a whole family of tests stand when at most [rate] of the kept ones may be chance. */
    fun discoveries(
        p: List<Double>,
        rate: Double,
    ): List<Int> {
        val order = p.indices.sortedBy { p[it] }
        val last = order.indices.lastOrNull { p[order[it]] <= rate * (it + 1) / p.size } ?: return emptyList()
        return order.take(last + 1).sorted()
    }

    const val SEED = 20_261_222
    private const val ROUNDS = 2_000
    private const val MEMORY_DAYS = 5
    private const val MIN_FREE_DAYS = 3.0
    private const val RANK_VARIANCE = 1.06
    private const val ALMOST_ONE = 0.999999
    private const val EPS = 1e-9
}
