package dev.clavent.health.ui

import dev.clavent.R
import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthRepo
import dev.clavent.health.InMemoryHealthRepo
import dev.clavent.health.Measurement
import dev.clavent.health.MetricDay
import dev.clavent.health.Reading
import dev.clavent.signal.Usual
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** "Son 7 gün": a dot stands over its own day, and the band is the person's own or it is not there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w411dp-h1800dp-mdpi")
class WeekChartTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val today = LocalDate.of(2026, 12, 12)
    private val now = at(0, 20)

    private fun at(
        back: Long,
        hour: Int,
    ) = today.minusDays(back).atTime(LocalTime.of(hour, 0)).atZone(zone).toInstant().toEpochMilli()

    private fun pressure(
        back: Long,
        systolic: Double,
        hour: Int = 9,
    ): Measurement {
        val reading = Reading(systolic, systolic - 40)
        return Measurement(0, HealthMetric.BLOOD_PRESSURE, at(back, hour), reading, "manual")
    }

    private fun steps(
        back: Long,
        count: Double,
        hour: Int,
    ) = Measurement(metric = HealthMetric.STEPS, takenAt = at(back, hour), reading = Reading(count), source = "x")

    private fun first(vararg rows: Measurement) = weekPoints(rows.toList(), today, zone) { it.v1 }

    @Test fun `a dot stands in the column of its day`() {
        val points = first(pressure(6, 120.0), pressure(1, 124.0), pressure(0, 122.0, 23))
        assertEquals(listOf(0, 5, 6), points.map { it.day })
        points.forEach { assertTrue("$it", it.x > it.day / 7f && it.x < (it.day + 1) / 7f) }
    }

    @Test fun `two readings of a day keep their order inside it`() {
        val points = first(pressure(2, 120.0, 8), pressure(2, 130.0, 22))
        assertEquals(listOf(4, 4), points.map { it.day })
        assertTrue(points[0].x < points[1].x)
    }

    @Test fun `the part of the eighth day that seven times 24 hours reach is not on the chart`() {
        val points = first(pressure(7, 120.0, 22), pressure(3, 121.0))
        assertEquals(listOf(3), points.map { it.day })
    }

    @Test fun `a running count is one dot a day`() {
        val points = first(steps(1, 2_000.0, 9), steps(1, 6_000.0, 22), steps(0, 1_000.0, 9))
        assertEquals(listOf(5 to 6_000.0, 6 to 1_000.0), points.map { it.day to it.value })
    }

    @Test fun `the line does not run over a day without a record`() {
        val points = first(pressure(6, 120.0), pressure(5, 121.0), pressure(2, 122.0), pressure(1, 123.0))
        assertEquals(listOf(listOf(0, 1), listOf(4, 5)), weekRuns(points).map { run -> run.map { it.day } })
    }

    private fun filled(days: Int): HealthRepo =
        InMemoryHealthRepo().also { repo ->
            runBlocking { for (back in 1L..days.toLong()) repo.upsert(pressure(back, 110.0 + back)) }
        }

    @Test fun `the band is where eight of ten of the person's own days fall`() =
        runBlocking {
            val (systolic, diastolic) = usualPressure(filled(11), now, zone)
            assertEquals(116.0, systolic.median, 1e-9)
            assertTrue("$systolic", systolic.low in 105.0..112.0 && systolic.high in 120.0..125.0)
            assertEquals(76.0, diastolic.median, 1e-9)
        }

    @Test fun `nine recorded days make no band, ten do`() =
        runBlocking {
            assertEquals(0, usualPressure(filled(9), now, zone).size)
            assertEquals(2, usualPressure(filled(10), now, zone).size)
        }

    private fun shown(usual: List<Usual>): Pair<List<String>, String> {
        val rows = (0L..6L).map { pressure(6 - it, 118.0 + it) }
        val day = MetricDay(HealthMetric.BLOOD_PRESSURE, rows.last(), rows)
        val harness = ComposeRenderHarness()
        try {
            val at = HealthNow(zone, now, usual)
            val activity = harness.render { todaySections(listOf(day), InMemoryHealthRepo(), at, { null }, {}) }
            return harness.allTexts(activity) to activity.getString(R.string.health_usual_range)
        } finally {
            harness.dispose()
        }
    }

    @Test fun `without a band nothing is said about a range`() {
        val (texts, label) = shown(emptyList())
        assertTrue("$texts", label !in texts)
    }

    @Test fun `the band is called the person's own, not normal`() {
        val (texts, label) = shown(listOf(Usual(120.0, 114.0, 126.0, 12), Usual(80.0, 74.0, 86.0, 12)))
        assertTrue("$texts", label in texts)
        assertTrue(label, "ormal" !in label && label.startsWith("Senin"))
    }
}
