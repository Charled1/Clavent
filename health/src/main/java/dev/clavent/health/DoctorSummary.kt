package dev.clavent.health

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * ADR-0045 slice 4: what "Doktora götür" puts on paper for the last three months (user decision): tracked readings
 * (count, latest, lowest, highest, average), medicines with adherence, confirmed labs with the lab's range, and the
 * user's own complaints, reports and doctor notes. Numbers and the user's words only; never an interpretation.
 */
data class DoctorSummary(
    val from: LocalDate,
    val to: LocalDate,
    val metrics: List<MetricLine>,
    val meds: List<MedLine>,
    val labs: List<LabResult>,
    val complaints: List<HealthEntry>,
    val reports: List<HealthEntry>,
    val notes: List<HealthEntry>,
    /** The last measuring week with enough days in it. */
    val week: CuffWeek? = null,
    val questions: List<HealthEntry> = emptyList(),
    /** Blood pressures of a watch: counted on the page, never part of its numbers. */
    val watchPressures: Int = 0,
) {
    data class MetricLine(
        val metric: HealthMetric,
        val count: Int,
        val latest: Measurement,
        val lowest: Reading,
        val highest: Reading,
        val average: Reading,
    )

    data class MedLine(
        val med: Med,
        val adherence: Int?,
    )

    companion object {
        const val MONTHS = 3L

        suspend fun build(
            repo: HealthRepo,
            book: HealthBook,
            prefs: HealthPrefs,
            now: Long,
            zone: ZoneId,
            /** When the last measuring week began. */
            weekStart: LocalDate? = null,
            names: LabAnswers = LabAnswers(),
        ): DoctorSummary {
            val to = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
            val from = to.minusMonths(MONTHS)
            val start = from.atStartOfDay(zone).toInstant().toEpochMilli()
            var watch = 0
            val metrics =
                HealthMetric.entries.filter(prefs::tracked).mapNotNull { m ->
                    val (rows, unjudged) = repo.between(m, start, now).sortedBy { it.takenAt }.partition { it.judged }
                    watch += unjudged.size
                    if (rows.isEmpty()) return@mapNotNull null
                    val values = if (m == HealthMetric.WATER) dailyTotals(rows, zone) else rows.map { it.reading }
                    MetricLine(
                        metric = m,
                        count = rows.size,
                        latest = rows.last(),
                        lowest = values.minBy { it.v1 },
                        highest = values.maxBy { it.v1 },
                        average = average(values),
                    )
                }
            val logs = book.doses(start, now + 1)
            val meds =
                book.meds().filter { it.end == null || !it.end.isBefore(from) }.map { m ->
                    MedLine(m, MedSchedule.adherence(m, logs, start, now, zone))
                }
            val entries = book.entries(null, start, now + 1)
            return DoctorSummary(
                from = from,
                to = to,
                metrics = metrics,
                meds = meds,
                labs = labs(book.labs().filter { it.takenAt <= now }, start, names),
                complaints = entries.filter { it.type == EntryType.COMPLAINT },
                reports = entries.filter { it.type == EntryType.REPORT },
                notes = entries.filter { it.type == EntryType.DOCTOR_NOTE },
                week = weekStart?.takeIf { it >= from }?.let { CuffWeek.read(repo, it, zone) }?.takeIf { it.enough },
                questions = book.entries(EntryType.QUESTION, 0, now + 1).filter { it.endedAt == null }.reversed(),
                watchPressures = watch,
            )
        }

        /** The last three months, and before them only a test whose newest result lies outside its own range. */
        private fun labs(
            all: List<LabResult>,
            start: Long,
            names: LabAnswers,
        ): List<LabResult> {
            val old = LabHistory.lines(all, names).filter { it.outside && it.last.takenAt < start }.map { it.last }
            return old.sortedBy { it.takenAt } + all.filter { it.takenAt >= start }
        }

        private fun dailyTotals(
            rows: List<Measurement>,
            zone: ZoneId,
        ) = rows.groupBy { Instant.ofEpochMilli(it.takenAt).atZone(zone).toLocalDate() }.values.map { day -> Reading(day.sumOf { it.reading.v1 }) }

        private fun average(values: List<Reading>): Reading {
            val v2 = values.mapNotNull { it.v2 }
            return Reading(round1(values.map { it.v1 }.average()), if (v2.isEmpty()) null else round1(v2.average()))
        }

        private fun round1(d: Double) = Math.round(d * 10) / 10.0
    }
}
