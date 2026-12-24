package dev.clavent.health

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/**
 * One metric's records of a day as one number, the same number wherever a day is shown or judged. How the records are
 * written decides it: a glass of water is an amount, the watch's step count is a total read again and again, and a
 * night's sleep is often written a second time later in the day.
 */
object HealthDay {
    private val NOON = LocalTime.NOON
    private const val NAP_MINUTES = 180.0
    private const val NAP_SHARE = 0.5

    fun of(
        takenAt: Long,
        zone: ZoneId,
    ): LocalDate = Instant.ofEpochMilli(takenAt).atZone(zone).toLocalDate()

    /** [rows] of one metric, by day; a day without a record is left out. */
    fun byDay(
        rows: List<Measurement>,
        zone: ZoneId,
    ): Map<LocalDate, Double> = rows.groupBy { of(it.takenAt, zone) }.mapValues { (_, day) -> value(day, zone) }

    /** [day]: the records of one metric on one day, at least one. */
    private fun value(
        day: List<Measurement>,
        zone: ZoneId,
    ): Double =
        when (day.first().metric) {
            HealthMetric.WATER -> day.sumOf { it.reading.v1 }
            HealthMetric.STEPS -> day.maxOf { it.reading.v1 }
            HealthMetric.SLEEP -> slept(day, zone)
            else -> day.map { it.reading.v1 }.average()
        }

    /**
     * The longest record is the night. Another one is a nap only when it was written after noon and is clearly shorter
     * than the night; everything else is the same night read again, or half of it read too early. Naps are not told
     * apart from each other, so only the longest is added.
     */
    private fun slept(
        day: List<Measurement>,
        zone: ZoneId,
    ): Double {
        val night = day.maxBy { it.reading.v1 }
        val naps =
            (day - night).filter {
                val afternoon = Instant.ofEpochMilli(it.takenAt).atZone(zone).toLocalTime() >= NOON
                afternoon && it.reading.v1 <= minOf(NAP_MINUTES, night.reading.v1 * NAP_SHARE)
            }
        return night.reading.v1 + (naps.maxOfOrNull { it.reading.v1 } ?: 0.0)
    }
}
