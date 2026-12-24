package dev.clavent.health

import android.content.Context
import dev.clavent.R
import dev.clavent.health.ui.Normal
import dev.clavent.health.ui.normalText
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** The parts of the page; the user may leave any of them out before sharing. */
internal enum class SheetPart { WEEK, RANGE, READINGS, TRIALS, MEDS, LABS, QUESTIONS, COMPLAINTS, REPORTS, NOTES }

internal data class SheetRow(
    val cells: List<String>,
    /** The day that is shown but not counted. */
    val faint: Boolean = false,
    val strong: Boolean = false,
)

internal data class SheetSection(
    val part: SheetPart,
    val title: String,
    val intro: String? = null,
    val table: List<SheetRow> = emptyList(),
    val lines: List<String> = emptyList(),
)

/** The one page for the doctor: the screen and the PDF draw this same text, so nothing is shared that was not read. */
internal data class DoctorSheet(
    val title: String,
    val range: String,
    val sections: List<SheetSection>,
    val footer: String,
    val date: LocalDate,
) {
    fun without(hidden: Set<SheetPart>) = copy(sections = sections.filterNot { it.part in hidden })

    companion object {
        private val DAY = DateTimeFormatter.ofPattern("dd.MM.yyyy")

        /** [normals]: the person's own ranges of the last eight weeks. Parts without a record are left out. */
        fun of(
            c: Context,
            s: DoctorSummary,
            normals: List<Normal>,
            zone: ZoneId,
            trials: List<String> = emptyList(),
        ): DoctorSheet {
            val w = Writer(c, zone)
            val sections =
                listOfNotNull(
                    s.week?.let(w::week),
                    w.part(SheetPart.RANGE, R.string.health_pdf_own_range, normals.mapNotNull(w::range)),
                    w.part(SheetPart.READINGS, R.string.health_pdf_readings, s.metrics.map(w::reading) + w.watch(s.watchPressures)),
                    w.part(SheetPart.TRIALS, R.string.trial_title, trials),
                    w.part(SheetPart.MEDS, R.string.health_folder_meds, s.meds.map(w::med)),
                    w.part(SheetPart.LABS, R.string.health_folder_labs, s.labs.map(w::lab)),
                    w.part(SheetPart.QUESTIONS, R.string.health_folder_questions, s.questions.map { it.title }),
                    w.part(SheetPart.COMPLAINTS, R.string.health_folder_complaints, s.complaints.map(w::complaint)),
                    w.part(SheetPart.REPORTS, R.string.health_folder_reports, s.reports.map(w::note)),
                    w.part(SheetPart.NOTES, R.string.health_folder_notes, s.notes.map(w::note)),
                )
            return DoctorSheet(
                c.getString(R.string.health_pdf_title),
                c.getString(R.string.health_pdf_range, DAY.format(s.from), DAY.format(s.to)),
                sections,
                c.getString(R.string.health_pdf_footer),
                s.to,
            )
        }
    }

    /** The user's records as lines. Fixed forms only: no word here judges a value. */
    private class Writer(
        private val c: Context,
        private val zone: ZoneId,
    ) {
        private fun day(ms: Long) = DAY.format(Instant.ofEpochMilli(ms).atZone(zone))

        fun part(
            part: SheetPart,
            title: Int,
            lines: List<String>,
        ) = if (lines.isEmpty()) null else SheetSection(part, c.getString(title), lines = lines)

        fun week(w: CuffWeek): SheetSection {
            val name = DateTimeFormatter.ofPattern("EEE d MMM", c.resources.configuration.locales[0])
            val none = c.getString(R.string.health_pdf_not_measured)
            val text = { r: Reading? -> r?.let { HealthFormat.value(HealthMetric.BLOOD_PRESSURE, it) } ?: none }
            val head =
                SheetRow(
                    listOf(
                        c.getString(R.string.health_metric_blood_pressure),
                        c.getString(R.string.health_week_morning),
                        c.getString(R.string.health_week_evening),
                    ),
                    strong = true,
                )
            val days =
                (0 until CuffWeek.DAYS).map {
                    val d = w.start.plusDays(it)
                    val label = name.format(d)
                    val first = it == 0L
                    val shown = if (first) c.getString(R.string.health_pdf_not_counted, label) else label
                    SheetRow(listOf(shown, text(w.slot(d, false).average), text(w.slot(d, true).average)), faint = first)
                }
            val average = SheetRow(listOf(c.getString(R.string.health_pdf_average), text(w.average(false)), text(w.average(true))), strong = true)
            return SheetSection(
                SheetPart.WEEK,
                c.getString(R.string.health_pdf_week),
                c.getString(R.string.health_pdf_week_how, DAY.format(w.start), DAY.format(w.end)),
                listOf(head) + days + average,
            )
        }

        fun range(n: Normal): String? {
            val u = n.usual ?: return null
            val name = c.getString(HEALTH_METRIC_LABELS.getValue(n.metric))
            val unit = n.metric.unit
            val lower = n.lower?.let { " / " + normalText(n.metric, it.low) + "–" + normalText(n.metric, it.high) }.orEmpty()
            val span = (normalText(n.metric, u.low) + "–" + normalText(n.metric, u.high) + lower + " " + unit).trim()
            return c.resources.getQuantityString(R.plurals.health_pdf_own_line, n.days.size, name, span, n.days.size)
        }

        fun reading(m: DoctorSummary.MetricLine): String {
            val unit = m.metric.unit
            val v = { r: Reading -> (HealthFormat.value(m.metric, r) + " " + unit).trim() }
            return c.getString(
                R.string.health_pdf_metric,
                c.getString(HEALTH_METRIC_LABELS.getValue(m.metric)),
                v(m.latest.reading) + " (" + day(m.latest.takenAt) + ")",
                v(m.lowest),
                v(m.highest),
                v(m.average),
                m.count,
            )
        }

        fun watch(count: Int) = if (count > 0) listOf(c.getString(R.string.health_pdf_watch, count)) else emptyList()

        fun med(l: DoctorSummary.MedLine): String {
            val m = l.med
            val until = m.end?.let { " – ${DAY.format(it)}" }.orEmpty()
            val taken = l.adherence?.let { ", " + c.getString(R.string.health_adherence, it) }.orEmpty()
            return c.getString(R.string.health_pdf_med, m.name, m.dose, rhythm(c, m.frequency), m.times.joinToString(", "), DAY.format(m.start)) + until + taken
        }

        fun lab(l: LabResult): String {
            val value = "${l.test} ${l.valueText} ${l.unit}".trim() + ", " + day(l.takenAt)
            if (l.rangeText.isEmpty()) return value
            val side =
                when (l.side()) {
                    -1 -> ", " + c.getString(R.string.health_lab_below)
                    1 -> ", " + c.getString(R.string.health_lab_above)
                    else -> ""
                }
            return value + ". " + c.getString(R.string.health_pdf_lab_range, l.rangeText) + side
        }

        fun complaint(e: HealthEntry): String {
            val state = e.endedAt?.let { c.getString(R.string.health_complaint_ended, day(it)) } ?: c.getString(R.string.health_complaint_ongoing)
            return "${day(e.at)}: ${e.title}, $state" + e.body?.let { ". $it" }.orEmpty()
        }

        fun note(e: HealthEntry) = "${day(e.at)}: ${e.title}" + e.body?.let { ". $it" }.orEmpty()
    }
}
