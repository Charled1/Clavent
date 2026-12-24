package dev.clavent.health.ui

import dev.clavent.health.HealthDay
import dev.clavent.health.HealthFormat
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthRepo
import dev.clavent.health.Measurement
import dev.clavent.health.Reading
import dev.clavent.health.judged
import dev.clavent.signal.DaySeries
import dev.clavent.signal.Deviations
import dev.clavent.signal.Usual
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** Mornings and evenings of a blood pressure are compared with their own kind; everything else has one number a day. */
internal enum class DayTime { DAY, MORNING, EVENING }

/** Where today stands in the person's own range. */
internal enum class Spot { LOW, LOW_END, INSIDE, HIGH_END, HIGH }

/** One metric against the person's own last eight weeks (ADR-0113). */
internal data class Normal(
    val metric: HealthMetric,
    val time: DayTime,
    /** The recorded days before today, oldest first. */
    val days: List<Pair<LocalDate, Double>>,
    /** Null with fewer than ten of them: then nothing is claimed. */
    val usual: Usual?,
    val today: Double?,
    /** Diastolic, for a blood pressure. */
    val lower: Usual? = null,
    val lowerToday: Double? = null,
) {
    /** Less than twenty days make a rough range. */
    val rough: Boolean get() = days.size < SURE_DAYS

    /** -1 at the low edge of the range, 1 at the high one; null without a range or a number today. */
    val position: Float?
        get() {
            val u = usual ?: return null
            val v = today ?: return null
            val side = if (v >= u.median) u.high - u.median else u.median - u.low
            return if (side <= 0) 0f else ((v - u.median) / side).toFloat().coerceIn(-FAR, FAR)
        }

    val spot: Spot?
        get() {
            val at = position ?: return null
            // A day's steps grow until midnight, so few of them are not few yet.
            val growing = metric == HealthMetric.STEPS && at < 0
            return when {
                growing -> Spot.INSIDE
                at > 1f -> Spot.HIGH
                at < -1f -> Spot.LOW
                at >= NEAR -> Spot.HIGH_END
                at <= -NEAR -> Spot.LOW_END
                else -> Spot.INSIDE
            }
        }

    val outside: Boolean get() = spot == Spot.HIGH || spot == Spot.LOW

    companion object {
        const val SURE_DAYS = 20
        private const val NEAR = 0.6f
        private const val FAR = 2f

        /** Blood sugar is left out: before and after a meal are different numbers. Water is a goal, not a normal. */
        val METRICS =
            listOf(
                HealthMetric.BLOOD_PRESSURE,
                HealthMetric.SLEEP,
                HealthMetric.PULSE,
                HealthMetric.SPO2,
                HealthMetric.STEPS,
                HealthMetric.WEIGHT,
            )
    }
}

private const val DAY_MS = 86_400_000L
private const val NOON = 12

/** The rows one [Normal] is made of. */
internal suspend fun normalRows(
    repo: HealthRepo,
    metric: HealthMetric,
    now: Long,
): List<Measurement> = repo.between(metric, now - (Deviations.WINDOW + 1) * DAY_MS, now)

/** Null without a judged record. */
internal fun normalOf(
    metric: HealthMetric,
    rows: List<Measurement>,
    now: Long,
    zone: ZoneId,
): Normal? {
    val judged = rows.filter { it.judged }
    if (metric !in Normal.METRICS || judged.isEmpty()) return null
    val today = HealthDay.of(now, zone)
    if (metric != HealthMetric.BLOOD_PRESSURE) {
        val days = HealthDay.byDay(judged, zone)
        return normal(metric, DayTime.DAY, days, today)
    }

    fun morning(m: Measurement) = Instant.ofEpochMilli(m.takenAt).atZone(zone).hour < NOON
    val early = morning(judged.maxBy { it.takenAt })
    val kind = judged.filter { morning(it) == early }

    fun byDay(value: (Reading) -> Double?) =
        kind.mapNotNull { m -> value(m.reading)?.let { HealthDay.of(m.takenAt, zone) to it } }
            .groupBy({ it.first }, { it.second }).mapValues { (_, l) -> l.average() }
    val systolic = normal(metric, if (early) DayTime.MORNING else DayTime.EVENING, byDay { it.v1 }, today)
    val diastolic = byDay { it.v2 }
    return systolic.copy(lower = ownRange(diastolic, today), lowerToday = diastolic[today])
}

private fun normal(
    metric: HealthMetric,
    time: DayTime,
    days: Map<LocalDate, Double>,
    today: LocalDate,
): Normal {
    val past = days.entries.filter { it.key < today && it.key >= today.minusDays(Deviations.WINDOW) }.sortedBy { it.key }
    return Normal(metric, time, past.map { it.key to it.value }, ownRange(days, today), days[today])
}

/** Where eight of ten of the own days fall, without any widening. */
internal fun ownRange(
    days: Map<LocalDate, Double>,
    today: LocalDate,
): Usual? = Deviations.usual(DaySeries("", days), today, minSpread = 0.0)

/** Which metric leads the page: one with a range and a number today, then one with a range, then the most recorded one. */
internal fun leadingNormal(all: Map<HealthMetric, Normal>): Normal? {
    val known = Normal.METRICS.mapNotNull { all[it] }
    return known.firstOrNull { it.usual != null && it.today != null }
        ?: known.firstOrNull { it.usual != null }
        ?: known.filter { it.days.isNotEmpty() || it.today != null }.maxByOrNull { it.days.size }
}

/** One column of the mound: the days in it, and whether it lies inside the range. */
internal data class MoundColumn(
    val from: Double,
    val count: Int,
    val inside: Boolean,
)

/** The mound's ruler: equal columns of [step] from [start]. */
internal data class Mound(
    val start: Double,
    val step: Double,
    val columns: List<MoundColumn>,
) {
    fun columnOf(v: Double): Int = ((v - start) / step).toInt().coerceIn(columns.indices)

    val tallest: Int get() = columns.maxOf { it.count }
}

/** Every recorded day in the column of its value; the columns widen when the days lie far apart. */
internal fun moundOf(n: Normal): Mound {
    val values = n.days.map { it.second }
    val shown = values + listOfNotNull(n.today)
    var step = STEPS[n.metric] ?: 1.0

    fun column(v: Double) = Math.floor(v / step).toLong()
    while (column(shown.max()) - column(shown.min()) + 1 > MOST_COLUMNS - 2) step *= 2
    val first = column(shown.min())
    val used = (column(shown.max()) - first + 1).toInt()
    val count = maxOf(used + 2, FEWEST_COLUMNS)
    val start = first - (count - used) / 2
    val low = n.usual?.let { column(it.low) }
    val high = n.usual?.let { column(it.high) }
    val columns =
        (0 until count).map { i ->
            val at = start + i
            val inside = low != null && high != null && at in low..high
            MoundColumn(at * step, values.count { column(it) == at }, inside)
        }
    return Mound(start * step, step, columns)
}

/** A column's width at first: small enough to show a shape, wide enough to stack. */
private val STEPS =
    mapOf(
        HealthMetric.BLOOD_PRESSURE to 2.0,
        HealthMetric.PULSE to 2.0,
        HealthMetric.SPO2 to 1.0,
        HealthMetric.SLEEP to 20.0,
        HealthMetric.STEPS to 1000.0,
        HealthMetric.WEIGHT to 0.5,
    )
private const val MOST_COLUMNS = 19
private const val FEWEST_COLUMNS = 13
private const val SLEEP_ROUND = 5
private const val STEPS_ROUND = 100

/** A day's number the way the page says it: whole, a night to five minutes, steps to a hundred. */
internal fun normalText(
    metric: HealthMetric,
    v: Double,
    exact: Boolean = false,
): String =
    when (metric) {
        HealthMetric.SLEEP ->
            HealthFormat.value(metric, Reading(if (exact) v else ((v / SLEEP_ROUND).roundToInt() * SLEEP_ROUND).toDouble()))
        HealthMetric.STEPS -> (if (exact) v.roundToLong() else (v / STEPS_ROUND).roundToLong() * STEPS_ROUND).toString()
        HealthMetric.WEIGHT -> HealthFormat.value(metric, Reading((v * 10).roundToLong() / 10.0))
        else -> v.roundToLong().toString()
    }
