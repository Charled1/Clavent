package dev.clavent.health.ui

import dev.clavent.health.HealthMetric
import dev.clavent.health.Measurement
import dev.clavent.health.MetricDay
import dev.clavent.health.Reading
import dev.clavent.sourceText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** 2.0 Sağlık (Stitch 15): the Today sections' pure helpers and the screen wiring over them. */
class HealthTodaySectionsTest {
    private val stepsToday = 6240.0
    private val stepsGoal = 8000.0

    private fun day(
        metric: HealthMetric,
        values: List<Double>,
    ) = MetricDay(
        metric,
        null,
        values.mapIndexed { i, v ->
            Measurement(metric = metric, takenAt = i.toLong(), reading = Reading(v), source = "manual")
        },
    )

    @Test
    fun `week average needs two readings and averages the week`() {
        val pulse = day(HealthMetric.PULSE, listOf(70.0, 72.0, 74.0))
        assertEquals(72.0, weekAverage(listOf(pulse), HealthMetric.PULSE)!!, 0.001)
        assertNull(weekAverage(listOf(day(HealthMetric.PULSE, listOf(70.0))), HealthMetric.PULSE))
        assertNull(weekAverage(listOf(pulse), HealthMetric.STEPS))
    }

    @Test
    fun `goal and quality fractions clamp to one`() {
        assertEquals(0f, goalFraction(0.0, stepsGoal), 0.001f)
        assertEquals(0.78f, goalFraction(stepsToday, stepsGoal), 0.001f)
        assertEquals(1f, goalFraction(stepsGoal * 2, stepsGoal), 0.001f)
        assertEquals(0f, qualityFraction(0), 0.001f)
        assertEquals(0.85f, qualityFraction(85), 0.001f)
        assertEquals(1f, qualityFraction(120), 0.001f)
    }

    @Test
    fun `grouped number follows the locale separator`() {
        assertEquals("6.240", groupedNumber(stepsToday, Locale.forLanguageTag("tr")))
        assertEquals("6,240", groupedNumber(stepsToday, Locale.US))
    }

    @Test
    fun `week day labels are seven short weekdays ending today`() {
        val saturday = LocalDate.of(2026, 12, 12)
        val labels = weekDayLabels(saturday, Locale.US)
        assertEquals(7, labels.size)
        assertEquals("Sat", labels.last())
        assertEquals("Sun", labels.first())
    }

    @Test
    fun `today keeps every section and feature of the old tab`() {
        val src = sourceText("src/main/java/dev/clavent/health/ui/HealthScreen.kt")
        listOf(
            "todaySections(",
            "heroGrid(",
            "glucoseCard(",
            "weekChartSection(",
            "weekChartCard(",
            "sleepCard(",
            "healthNoteCard(",
            "WaterTile(",
            "MetricPage(",
            "OwnNormal(",
            "Dangers(",
            "NextDoseCard(",
            "GoalCards(",
            "healthSettingsCard(",
            "R.string.health_footer_private",
            "R.string.health_glucose_add",
            "R.string.health_week_chart_desc",
            "contentDescription",
        ).forEach { assertTrue(it, src.contains(it)) }
    }

    @Test
    fun `new health strings exist in both languages`() {
        fun keys(dir: String) =
            Regex("""name="(health_[a-z_]+)"""")
                .findAll(File("src/main/res/$dir/strings_health.xml").readText())
                .map { it.groupValues[1] }
                .toSet()
        val en = keys("values")
        val tr = keys("values-tr")
        listOf(
            "health_topbar_sub",
            "health_glucose_add",
            "health_sys",
            "health_dia",
            "health_usual_range",
            "health_sleep_quality",
            "health_note_section",
            "health_note_pulse",
            "health_note_sleep",
            "health_footer_private",
            "health_steps_of",
            "health_week_chart_desc",
            "health_refresh",
        ).forEach { assertTrue(it, it in en && it in tr) }
    }
}
