package dev.clavent.signal

import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.random.Random

/** One future day: the middle and the range eight of ten runs fall in. */
data class ForecastDay(
    val date: LocalDate,
    val low: Double,
    val mid: Double,
    val high: Double,
)

/** The balance until the period ends. [belowZero]: the share of runs that went under zero on any day. */
data class BalanceForecast(
    val days: List<ForecastDay>,
    val belowZero: Double,
) {
    val last: ForecastDay get() = days.last()
}

object Forecast {
    /** The range the mean of the next seven days should fall in, eight times out of ten; null with too little history. */
    fun week(
        s: DaySeries,
        today: LocalDate,
    ): Pair<Double, Double>? {
        val past = s.before(today).filter { it.first >= today.minusDays(HISTORY) }
        if (past.size < MIN_DAYS) return null
        val pools = pools(past)
        val random = Random(Stats.SEED)
        val dates = (1..7).map { today.plusDays(it.toLong()) }
        val means = List(RUNS) { dates.map { pools.getValue(Days.weekend(it)).random(random) }.average() }
        return Stats.quantile(means, LOW) to Stats.quantile(means, HIGH)
    }

    private fun pools(past: List<Pair<LocalDate, Double>>): Map<Boolean, List<Double>> {
        val (weekend, workday) = past.partition { Days.weekend(it.first) }
        return mapOf(true to weekend, false to workday).mapValues { (_, l) -> l.ifEmpty { past }.map { it.second } }
    }

    private const val MIN_DAYS = 14
    private const val HISTORY = 84L
    private const val RUNS = 2_000
    private const val LOW = 0.1
    private const val HIGH = 0.9

    /**
     * Replays the user's own past days: each future day draws a past day of the same kind (weekend or workday), and the
     * [known] payments fall on their dates. Null: too little history, or nothing left of the period.
     */
    fun balance(
        now: Double,
        spend: DaySeries,
        known: List<Pair<LocalDate, Double>>,
        today: LocalDate,
        until: LocalDate,
    ): BalanceForecast? {
        val past = spend.before(today).filter { it.first >= today.minusDays(HISTORY) }
        val left = ChronoUnit.DAYS.between(today, until).toInt()
        if (past.size < MIN_DAYS || left < 1) return null
        val pools = pools(past)
        val dates = (1..left).map { today.plusDays(it.toLong()) }
        val due = dates.map { d -> known.filter { it.first == d }.sumOf { it.second } }
        val random = Random(Stats.SEED)
        val runs = List(left) { DoubleArray(RUNS) }
        var under = 0
        repeat(RUNS) { run ->
            var balance = now
            var broke = false
            dates.forEachIndexed { i, d ->
                balance -= pools.getValue(Days.weekend(d)).random(random) + due[i]
                runs[i][run] = balance
                if (balance < 0) broke = true
            }
            if (broke) under++
        }
        val days =
            dates.mapIndexed { i, d ->
                val v = runs[i].asList()
                ForecastDay(d, Stats.quantile(v, LOW), Stats.median(v), Stats.quantile(v, HIGH))
            }
        return BalanceForecast(days, under.toDouble() / RUNS)
    }
}
