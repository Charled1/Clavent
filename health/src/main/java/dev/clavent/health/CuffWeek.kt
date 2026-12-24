package dev.clavent.health

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.math.roundToLong

/** One morning or evening of a measuring week: how many cuff readings it has and their average. */
data class WeekSlot(
    val date: LocalDate,
    val evening: Boolean,
    val readings: Int,
    val average: Reading?,
) {
    val done: Boolean get() = readings >= CuffWeek.TWICE
}

/**
 * Seven days with the cuff, twice in the morning and twice in the evening (ADR-0113, after NICE NG136 and the ESH home
 * guideline). The first day is on the page but never in the average, and a watch's pressure is not here at all.
 */
data class CuffWeek(
    val start: LocalDate,
    val slots: List<WeekSlot>,
) {
    val end: LocalDate get() = start.plusDays(DAYS - 1)

    fun slot(
        date: LocalDate,
        evening: Boolean,
    ): WeekSlot = slots.first { it.date == date && it.evening == evening }

    /** Of the mornings or the evenings, without the first day; null when none was measured. */
    fun average(evening: Boolean): Reading? = averageOf(counted.filter { it.evening == evening }.mapNotNull { it.average })

    /** Days after the first one that have a reading. */
    val days: Int get() = counted.filter { it.readings > 0 }.map { it.date }.distinct().size

    /** With fewer days an average says little, so none is shown. */
    val enough: Boolean get() = days >= LEAST_DAYS

    private val counted get() = slots.filter { it.date != start }

    companion object {
        const val DAYS = 7L
        const val TWICE = 2
        const val LEAST_DAYS = 3
        private const val NOON = 12

        /** Someone who measures before going to bed at half past twelve still measures that evening. */
        private const val NIGHT = 4

        /** The day and the half of it a moment belongs to. */
        fun place(
            at: Long,
            zone: ZoneId,
        ): Pair<LocalDate, Boolean> {
            val t = Instant.ofEpochMilli(at).atZone(zone)
            return if (t.hour < NIGHT) t.toLocalDate().minusDays(1) to true else t.toLocalDate() to (t.hour >= NOON)
        }

        /** [rows] are blood pressures; the ones from a watch are left out here. */
        fun of(
            start: LocalDate,
            rows: List<Measurement>,
            zone: ZoneId,
        ): CuffWeek {
            val by = rows.filter { it.metric == HealthMetric.BLOOD_PRESSURE && it.judged }.groupBy { place(it.takenAt, zone) }
            val slots =
                (0 until DAYS).flatMap { d ->
                    listOf(false, true).map { evening ->
                        val date = start.plusDays(d)
                        val read = by[date to evening].orEmpty().map { it.reading }
                        WeekSlot(date, evening, read.size, averageOf(read))
                    }
                }
            return CuffWeek(start, slots)
        }

        suspend fun read(
            repo: HealthRepo,
            start: LocalDate,
            zone: ZoneId,
        ): CuffWeek {
            val from = start.atStartOfDay(zone).toInstant().toEpochMilli()
            val to = start.plusDays(DAYS + 1).atStartOfDay(zone).toInstant().toEpochMilli()
            return of(start, repo.between(HealthMetric.BLOOD_PRESSURE, from, to), zone)
        }

        private fun averageOf(list: List<Reading>): Reading? {
            if (list.isEmpty()) return null
            val lower = list.mapNotNull { it.v2 }
            return Reading(
                list.map { it.v1 }.average().roundToLong().toDouble(),
                lower.takeIf { it.isNotEmpty() }?.average()?.roundToLong()?.toDouble(),
            )
        }
    }
}
