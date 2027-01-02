package dev.clavent.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.health.HealthDay
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthRepo
import dev.clavent.health.Measurement
import dev.clavent.health.Reading
import dev.clavent.health.judged
import dev.clavent.signal.Deviations
import dev.clavent.signal.Usual
import dev.clavent.ui.theme.Space
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

private const val DAYS = 7
private const val SECONDS_IN_DAY = 86_400f
private const val DAY_MS = 86_400_000L

/** A day's readings keep to the middle of its column, so that none stands between two day names. */
private const val COLUMN_START = 0.2f
private const val COLUMN_SPAN = 0.6f
private const val MIDDAY = 0.5f
private const val BAND_ALPHA = 0.14f

/** What the Today tab is drawn against: the moment, and the user's own range for the two pressure lines. */
internal data class HealthNow(
    val zone: ZoneId,
    val now: Long,
    /** Systolic, then diastolic; empty until there are enough recorded days. */
    val pressure: List<Usual> = emptyList(),
    val normals: Map<HealthMetric, Normal> = emptyMap(),
) {
    val today: LocalDate get() = HealthDay.of(now, zone)
}

/** A dot of the week chart: [day] 0 is six days ago and 6 is today, [x] runs from 0 to 1 over the seven columns. */
internal data class WeekPoint(
    val day: Int,
    val x: Float,
    val value: Double,
)

/** Every reading over its own day; steps and sleep, which make up one number a day, as that number. */
internal fun weekPoints(
    rows: List<Measurement>,
    today: LocalDate,
    zone: ZoneId,
    value: (Reading) -> Double?,
): List<WeekPoint> {
    val (daily, single) = rows.partition { it.metric == HealthMetric.STEPS || it.metric == HealthMetric.SLEEP }
    return HealthDay.byDay(daily, zone).mapNotNull { (day, v) -> weekPoint(day, today, MIDDAY, v) } +
        single.mapNotNull { m ->
            val at = Instant.ofEpochMilli(m.takenAt).atZone(zone)
            val part = at.toLocalTime().toSecondOfDay() / SECONDS_IN_DAY
            value(m.reading)?.let { weekPoint(at.toLocalDate(), today, part, it) }
        }
}

/** Null for a day outside the week: seven times 24 hours reach into an eighth. */
private fun weekPoint(
    day: LocalDate,
    today: LocalDate,
    part: Float,
    value: Double,
): WeekPoint? {
    val column = DAYS - 1 - ChronoUnit.DAYS.between(day, today).toInt()
    if (column !in 0 until DAYS) return null
    return WeekPoint(column, axis(column + COLUMN_START + COLUMN_SPAN * part, DAYS, 1f), value)
}

/** The stretches a line may be drawn through; a day without a record ends one. */
internal fun weekRuns(points: List<WeekPoint>): List<List<WeekPoint>> {
    val runs = mutableListOf<MutableList<WeekPoint>>()
    for (p in points.sortedBy { it.x }) {
        val last = runs.lastOrNull()
        if (last == null || p.day - last.last().day > 1) runs += mutableListOf(p) else last += p
    }
    return runs
}

/** The person's own range for systolic and diastolic (ADR-0100); empty with fewer than ten recorded days. */
internal suspend fun usualPressure(
    repo: HealthRepo,
    now: Long,
    zone: ZoneId,
): List<Usual> {
    val rows = repo.between(HealthMetric.BLOOD_PRESSURE, now - (Deviations.WINDOW + 1) * DAY_MS, now).filter { it.judged }

    fun usual(value: (Reading) -> Double?): Usual? {
        val read = rows.mapNotNull { m -> value(m.reading)?.let { HealthDay.of(m.takenAt, zone) to it } }
        val days = read.groupBy({ it.first }, { it.second }).mapValues { (_, l) -> l.average() }
        return ownRange(days, HealthDay.of(now, zone))
    }
    val systolic = usual { it.v1 }
    val diastolic = usual { it.v2 }
    return if (systolic == null || diastolic == null) emptyList() else listOf(systolic, diastolic)
}

internal data class WeekLine(
    val points: List<WeekPoint>,
    val color: Color,
    val usual: Usual? = null,
)

/** Smoothed lines on one scale (Stitch 15) over the person's own bands; a dot at the newest and at a lone reading. */
@Composable
internal fun WeekLines(
    lines: List<WeekLine>,
    modifier: Modifier,
) {
    Canvas(modifier.padding(top = Space.sm)) {
        val bands = lines.mapNotNull { it.usual }
        val all = lines.flatMap { line -> line.points.map { it.value } } + bands.flatMap { listOf(it.low, it.high) }
        val lo = all.min()
        val hi = all.max().let { if (it == lo) lo + 1 else it }

        fun y(v: Double) = axis(v, hi - lo, 0f, size.height, lo)
        lines.forEach { line ->
            line.usual?.let {
                val top = y(it.high)
                drawRect(line.color.copy(alpha = BAND_ALPHA), Offset(0f, top), Size(size.width, y(it.low) - top))
            }
        }
        lines.forEach { line ->
            val runs = weekRuns(line.points)
            runs.forEach { run ->
                val dots = run.map { Offset(size.width * it.x, y(it.value)) }
                if (dots.size > 1) drawPath(smooth(dots), line.color, style = Stroke(width = 2.2.dp.toPx()))
                if (dots.size == 1 || run === runs.last()) dot(line.color, dots.last())
            }
        }
    }
}

private fun DrawScope.dot(
    color: Color,
    at: Offset,
) = drawCircle(color, radius = Space.xs.toPx(), center = at)

private fun smooth(points: List<Offset>): Path {
    val path = Path()
    path.moveTo(points.first().x, points.first().y)
    for (i in 1 until points.lastIndex) {
        val midX = (points[i].x + points[i + 1].x) / 2
        val midY = (points[i].y + points[i + 1].y) / 2
        path.quadraticTo(points[i].x, points[i].y, midX, midY)
    }
    path.lineTo(points.last().x, points.last().y)
    return path
}
