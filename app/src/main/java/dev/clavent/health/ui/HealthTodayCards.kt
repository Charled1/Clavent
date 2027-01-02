package dev.clavent.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.clavent.R
import dev.clavent.brain.ChartGeometry.axis
import dev.clavent.health.HealthFormat
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthRepo
import dev.clavent.health.HealthToday
import dev.clavent.health.Measurement
import dev.clavent.health.MetricDay
import dev.clavent.health.Reading
import dev.clavent.ui.settings.HEALTH_METRIC_LABELS
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpFilterChip
import dev.clavent.ui.theme.Group
import dev.clavent.ui.theme.Radius
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.StateDot
import dev.clavent.ui.theme.TitledSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.NumberFormat
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

private val HERO_METRICS =
    listOf(HealthMetric.BLOOD_PRESSURE, HealthMetric.PULSE, HealthMetric.SPO2, HealthMetric.STEPS)

private val WEEK_CHART_METRICS =
    listOf(HealthMetric.BLOOD_PRESSURE, HealthMetric.PULSE, HealthMetric.SLEEP, HealthMetric.STEPS)

/** The last seven days as short weekday labels, oldest first (Stitch 15 chart axis). */
internal fun weekDayLabels(
    today: LocalDate,
    locale: Locale,
): List<String> =
    (WEEK_DAYS - 1 downTo 0).map {
        today.minusDays(it.toLong()).dayOfWeek.getDisplayName(TextStyle.SHORT, locale)
    }

private const val WEEK_DAYS = 7
private const val PERCENT = 100

/** Goal progress as a fraction in 0..1 (the steps ring). */
internal fun goalFraction(
    value: Double,
    goal: Double,
): Float = (value / goal).toFloat().coerceIn(0f, 1f)

/** Sleep quality 0-100 as a fraction in 0..1 (the sleep bar). */
internal fun qualityFraction(quality: Int): Float = quality.coerceIn(0, PERCENT).toFloat() / PERCENT

/** Grouped integer for the steps tile ("6.240" in tr, "6,240" in en). */
internal fun groupedNumber(
    value: Double,
    locale: Locale,
): String = NumberFormat.getIntegerInstance(locale).format(value.toLong())

/** This week's average of [metric]'s first value; null with fewer than two readings (no claim on thin data). */
internal fun weekAverage(
    days: List<MetricDay>,
    metric: HealthMetric,
): Double? {
    val week = days.firstOrNull { it.metric == metric }?.week.orEmpty()
    return if (week.size < 2) null else week.map { it.reading.v1 }.average()
}

@Composable
internal fun heroGrid(
    by: Map<HealthMetric, MetricDay>,
    goal: (HealthMetric) -> Double?,
    at: HealthNow,
    onOpen: (HealthMetric) -> Unit,
) {
    HERO_METRICS.mapNotNull { by[it] }.chunked(2).forEach { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
            row.forEach { d ->
                val stepGoal = if (d.metric == HealthMetric.STEPS) goal(d.metric) else null
                heroTile(d, stepGoal, at, Modifier.weight(1f)) { onOpen(d.metric) }
            }
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

@Composable
private fun heroTile(
    d: MetricDay,
    stepGoal: Double?,
    at: HealthNow,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(d.metric))
    val locale = LocalConfiguration.current.locales[0]
    Card(modifier, label, onClick) {
        Row(Modifier.fillMaxWidth()) {
            Text(
                label,
                Modifier.weight(1f),
                style = MaterialTheme.typography.labelMedium,
                color = Cp.colors.labelTertiary,
            )
            val last = d.latest
            if (d.metric == HealthMetric.STEPS && stepGoal != null && last != null) {
                goalRing(goalFraction(last.reading.v1, stepGoal))
            } else {
                StateDot(metricDotColor(d.metric), size = Space.sm)
            }
        }
        val last = d.latest
        if (last == null) {
            Text("—", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Cp.colors.labelTertiary)
            Text(
                stringResource(R.string.health_empty),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
            return@Card
        }
        heroValueRow(d, last, locale)
        RangeStrip(at.normals[d.metric])
        val subline =
            if (d.metric == HealthMetric.STEPS && stepGoal != null) {
                stringResource(
                    R.string.health_steps_of,
                    groupedNumber(last.reading.v1, locale),
                    groupedNumber(stepGoal, locale),
                )
            } else {
                time(last.takenAt, at.zone) + " · " + sourceLabel(last.source, last.metric)
            }
        Text(subline, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
    }
}

@Composable
private fun heroValueRow(
    d: MetricDay,
    last: Measurement,
    locale: Locale,
) {
    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        val value =
            if (d.metric == HealthMetric.STEPS) {
                groupedNumber(last.reading.v1, locale)
            } else {
                HealthFormat.value(d.metric, last.reading)
            }
        Text(
            value,
            fontSize = 22.sp,
            fontWeight = FontWeight.ExtraBold,
            color = Cp.colors.labelPrimary,
            maxLines = 1,
            softWrap = false,
        )
        Text(
            unitLabel(d.metric),
            Modifier.padding(bottom = Space.xxs),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelTertiary,
            maxLines = 1,
            softWrap = false,
        )
    }
}

private const val FULL_TURN = 360f
private const val QUARTER_TURN = 90f

@Composable
private fun goalRing(fraction: Float) {
    val c = Cp.colors
    Canvas(Modifier.size(Space.xxl)) {
        drawArc(c.bgModule, -QUARTER_TURN, FULL_TURN, useCenter = false, style = Stroke(width = Space.xs.toPx()))
        drawArc(
            c.accent,
            -QUARTER_TURN,
            axis(fraction, 1, FULL_TURN),
            useCenter = false,
            style = Stroke(width = Space.xs.toPx()),
        )
    }
}

@Composable
private fun metricDotColor(m: HealthMetric): Color =
    when (m) {
        HealthMetric.BLOOD_PRESSURE -> Cp.colors.accent
        HealthMetric.PULSE -> Cp.colors.error
        HealthMetric.SPO2 -> Cp.colors.success
        HealthMetric.GLUCOSE -> Cp.colors.warn
        HealthMetric.WATER -> Cp.colors.info
        else -> Cp.colors.labelTertiary
    }

@Composable
internal fun glucoseCard(
    d: MetricDay?,
    zone: ZoneId,
    onOpen: (HealthMetric) -> Unit,
) {
    val day = d ?: return
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(HealthMetric.GLUCOSE))
    TitledCard(label, { onOpen(HealthMetric.GLUCOSE) }) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val last = day.latest
                if (last == null) {
                    Text("—", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Cp.colors.labelTertiary)
                    Text(
                        stringResource(R.string.health_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = Cp.colors.labelTertiary,
                    )
                } else {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
                        Text(
                            HealthFormat.value(HealthMetric.GLUCOSE, last.reading),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.ExtraBold,
                            color = Cp.colors.labelPrimary,
                        )
                        Text(
                            unitLabel(HealthMetric.GLUCOSE),
                            Modifier.padding(bottom = Space.xxs),
                            style = MaterialTheme.typography.bodySmall,
                            color = Cp.colors.labelTertiary,
                        )
                    }
                    Text(
                        time(last.takenAt, zone) + " · " + sourceLabel(last.source, last.metric),
                        style = MaterialTheme.typography.bodySmall,
                        color = Cp.colors.labelTertiary,
                    )
                }
            }
            addPill { onOpen(HealthMetric.GLUCOSE) }
        }
    }
}

@Composable
private fun addPill(onClick: () -> Unit) {
    val label = stringResource(R.string.health_glucose_add)
    Row(
        Modifier.heightIn(min = Space.touch).clip(CircleShape).background(Cp.colors.accentSoft)
            .clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .padding(horizontal = Space.lg, vertical = Space.xs),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, style = MaterialTheme.typography.labelLarge, color = Cp.colors.accentText, maxLines = 1)
    }
}

@Composable
internal fun weekChartSection(
    days: List<MetricDay>,
    at: HealthNow,
    onOpen: (HealthMetric) -> Unit,
) {
    val options = WEEK_CHART_METRICS.filter { m -> days.any { it.metric == m } }
    if (options.isEmpty()) return
    var picked by remember { mutableStateOf(options.first().key) }
    val metric = options.firstOrNull { it.key == picked } ?: options.first()
    val day = days.first { it.metric == metric }
    TitledSection(stringResource(R.string.health_week)) {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(Space.sm),
        ) {
            options.forEach { m ->
                CpFilterChip(m == metric, { picked = m.key }, stringResource(HEALTH_METRIC_LABELS.getValue(m)))
            }
        }
        weekChartCard(day, at, onOpen)
    }
}

@Composable
private fun weekChartCard(
    day: MetricDay,
    at: HealthNow,
    onOpen: (HealthMetric) -> Unit,
) {
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(day.metric))
    Card(Modifier.fillMaxWidth(), label, { onOpen(day.metric) }) {
        val points = { value: (Reading) -> Double? -> weekPoints(day.week, at.today, at.zone, value) }
        val lines =
            if (day.metric == HealthMetric.BLOOD_PRESSURE) {
                listOf(
                    WeekLine(points { it.v1 }, PRESSURE_SYS, at.pressure.getOrNull(0)),
                    WeekLine(points { it.v2 }, Cp.colors.accent, at.pressure.getOrNull(1)),
                )
            } else {
                listOf(WeekLine(points { it.v1 }, Cp.colors.accent))
            }
        val drawn = day.week.size >= 2 && lines.any { it.points.isNotEmpty() }
        chartLegend(day.metric, banded = drawn && lines.any { it.usual != null })
        if (drawn) {
            val desc = stringResource(R.string.health_week_chart_desc, label)
            WeekLines(lines, Modifier.fillMaxWidth().height(88.dp).semantics { contentDescription = desc })
            chartDayLabels(at)
        } else {
            Text(
                stringResource(R.string.health_empty),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
    }
}

@Composable
private fun chartLegend(
    metric: HealthMetric,
    banded: Boolean,
) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (metric == HealthMetric.BLOOD_PRESSURE) {
            legendDot(PRESSURE_SYS, stringResource(R.string.health_sys))
            Spacer(Modifier.width(Space.sm))
            legendDot(Cp.colors.accent, stringResource(R.string.health_dia))
        } else {
            legendDot(Cp.colors.accent, stringResource(HEALTH_METRIC_LABELS.getValue(metric)))
        }
        Spacer(Modifier.weight(1f))
        if (banded) {
            Text(
                stringResource(R.string.health_usual_range),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
    }
}

@Composable
private fun legendDot(
    color: Color,
    text: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
        StateDot(color, size = Space.sm)
        Text(text, style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelSecondary)
    }
}

@Composable
private fun chartDayLabels(at: HealthNow) {
    val locale = LocalConfiguration.current.locales[0]
    val labels = weekDayLabels(at.today, locale)
    Row(Modifier.fillMaxWidth().padding(top = Space.sm)) {
        labels.forEachIndexed { i, text ->
            val lastDay = i == labels.lastIndex
            Text(
                text,
                Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.bodySmall,
                color = if (lastDay) Cp.colors.labelPrimary else Cp.colors.labelTertiary,
                fontWeight = if (lastDay) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
internal fun sleepCard(
    d: MetricDay?,
    normal: Normal?,
    zone: ZoneId,
    onOpen: (HealthMetric) -> Unit,
) {
    val day = d ?: return
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(HealthMetric.SLEEP))
    TitledCard(label, { onOpen(HealthMetric.SLEEP) }) {
        val last = day.latest
        if (last == null) {
            Text("—", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Cp.colors.labelTertiary)
            Text(
                stringResource(R.string.health_empty),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
            return@TitledCard
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(
                HealthFormat.value(HealthMetric.SLEEP, last.reading),
                fontSize = 26.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Cp.colors.labelPrimary,
            )
            Text(
                unitLabel(HealthMetric.SLEEP),
                Modifier.padding(bottom = Space.xxs),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
        RangeStrip(normal)
        last.reading.quality?.let { q ->
            Box(
                Modifier.fillMaxWidth().height(Space.md).clip(CircleShape).background(Cp.colors.bgModule),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(qualityFraction(q))
                        .fillMaxHeight()
                        .clip(CircleShape)
                        .background(Cp.colors.accent),
                )
            }
            legendDot(Cp.colors.accent, stringResource(R.string.health_sleep_quality, q))
        }
        Text(
            time(last.takenAt, zone) + " · " + sourceLabel(last.source, last.metric),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelTertiary,
        )
    }
}

@Composable
internal fun restTiles(
    by: Map<HealthMetric, MetricDay>,
    zone: ZoneId,
    goal: (HealthMetric) -> Double?,
    onOpen: (HealthMetric) -> Unit,
) {
    val tiles = listOfNotNull(by[HealthMetric.WEIGHT], by[HealthMetric.HEIGHT])
    if (tiles.isEmpty()) return
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(Space.sm)) {
        tiles.forEach { d ->
            val extra =
                if (d.metric == HealthMetric.WEIGHT) {
                    HealthToday.bmi(d.latest?.reading?.v1, by[HealthMetric.HEIGHT]?.latest?.reading?.v1)
                        ?.let { stringResource(R.string.health_bmi, String.format(Locale.ROOT, "%.1f", it)) }
                        ?: goal(d.metric)?.let { stringResource(R.string.health_goal_on_tile, goalText(d.metric, it)) }
                } else {
                    null
                }
            Tile(d, extra, zone, Modifier.weight(1f).fillMaxHeight()) { onOpen(d.metric) }
        }
    }
}

@Composable
internal fun healthNoteCard(days: List<MetricDay>) {
    val pulseAvg = weekAverage(days, HealthMetric.PULSE)
    val sleepAvg = if (pulseAvg == null) weekAverage(days, HealthMetric.SLEEP) else null
    val locale = LocalConfiguration.current.locales[0]
    val note =
        when {
            pulseAvg != null ->
                stringResource(R.string.health_note_pulse, groupedNumber(pulseAvg, locale))
            sleepAvg != null ->
                stringResource(
                    R.string.health_note_sleep,
                    HealthFormat.value(HealthMetric.SLEEP, Reading(sleepAvg)),
                )
            else -> return
        }
    Group(stringResource(R.string.health_note_section)) {
        Row(Modifier.padding(Space.lg), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.md)) {
            Box(
                Modifier.size(Space.xxl).clip(CircleShape).background(Cp.colors.accentSoft),
                contentAlignment = Alignment.Center,
            ) {
                Text("✦", color = Cp.colors.accentText, style = MaterialTheme.typography.titleMedium)
            }
            Text(note, Modifier.weight(1f), color = Cp.colors.labelPrimary)
        }
    }
}

@Composable
private fun Tile(
    d: MetricDay,
    extra: String?,
    zone: ZoneId,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(d.metric))
    Card(modifier, label, onClick) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary)
            extra?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary) }
        }
        val last = d.latest
        if (last == null) {
            Text("—", fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, color = Cp.colors.labelTertiary)
            Text(stringResource(R.string.health_empty), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
            return@Card
        }
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            Text(
                HealthFormat.value(d.metric, last.reading),
                fontSize = 22.sp,
                fontWeight = FontWeight.ExtraBold,
                color = Cp.colors.labelPrimary,
            )
            Text(
                unitLabel(d.metric),
                Modifier.padding(bottom = 3.dp),
                style = MaterialTheme.typography.bodySmall,
                color = Cp.colors.labelTertiary,
            )
        }
        Text(
            time(last.takenAt, zone) + " · " + sourceLabel(last.source, last.metric),
            style = MaterialTheme.typography.bodySmall,
            color = Cp.colors.labelTertiary,
        )
    }
}

@Composable
internal fun WaterTile(
    d: MetricDay,
    repo: HealthRepo,
    at: HealthNow,
    goal: Double?,
) {
    val scope = rememberCoroutineScope()
    val total = HealthToday.todayTotal(d.week, at.now, at.zone)
    val glasses = (total / HealthToday.GLASS_ML).toInt()
    val label = stringResource(HEALTH_METRIC_LABELS.getValue(HealthMetric.WATER))
    Card(Modifier.fillMaxWidth(), label, onClick = {
        scope.launch(Dispatchers.IO) { runCatching { HealthToday.addWater(repo, System.currentTimeMillis()) } }
    }) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = Cp.colors.labelTertiary)
            Text(
                pluralStringResource(
                    R.plurals.health_glasses,
                    glasses,
                    String.format(Locale.ROOT, "%.2f", total / 1000).trimEnd('0').trimEnd('.'),
                    glasses,
                ),
                style = MaterialTheme.typography.labelMedium,
                color = Cp.colors.labelSecondary,
            )
        }
        Row(Modifier.fillMaxWidth().padding(vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.xs)) {
            repeat(maxOf(goal?.let { (it / HealthToday.GLASS_ML).toInt() } ?: 8, glasses)) { i ->
                Box(Modifier.weight(1f).height(16.dp).clip(Radius.sm).background(if (i < glasses) WATER else Cp.colors.bgModule))
            }
        }
        Text(stringResource(R.string.health_water_tap), style = MaterialTheme.typography.bodySmall, color = Cp.colors.labelTertiary)
    }
}
