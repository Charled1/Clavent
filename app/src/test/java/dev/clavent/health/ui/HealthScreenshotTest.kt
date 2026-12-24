package dev.clavent.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.health.HealthMetric
import dev.clavent.health.InMemoryHealthRepo
import dev.clavent.health.Measurement
import dev.clavent.health.MetricDay
import dev.clavent.health.Reading
import dev.clavent.settings.AppSettings
import dev.clavent.signal.Usual
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId

/**
 * 2.0 Sağlık (Stitch 15, ADR-0060): the Today sections over fake readings, dark theme.
 * Re-record with: ./gradlew :app:testDebugUnitTest -Proborazzi.test.record=true
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(
    sdk = [35],
    qualifiers = "w411dp-h1800dp-mdpi",
    application = dev.clavent.ui.ScreenshotTestApplication::class,
)
class HealthScreenshotTest {
    private val zone: ZoneId = ZoneId.of("Europe/Istanbul")
    private val dayMs = 86_400_000L
    private val now = LocalDate.of(2026, 12, 12).atTime(13, 24).atZone(zone).toInstant().toEpochMilli()

    private fun readings(
        metric: HealthMetric,
        values: List<Double>,
        quality: Int? = null,
    ): List<Measurement> =
        values.mapIndexed { i, v ->
            Measurement(
                metric = metric,
                takenAt = now - (values.size - 1 - i) * dayMs,
                reading =
                    if (metric == HealthMetric.BLOOD_PRESSURE) {
                        Reading(v, v - 28.0)
                    } else {
                        Reading(v, quality = quality)
                    },
                source = "manual",
            )
        }

    private fun days(): List<MetricDay> {
        val bp = readings(HealthMetric.BLOOD_PRESSURE, listOf(112.0, 116.0, 111.0, 118.0, 114.0, 113.0, 115.0))
        val pulse = readings(HealthMetric.PULSE, listOf(74.0, 72.0, 75.0, 71.0, 73.0, 72.0, 73.0))
        val spo2 = readings(HealthMetric.SPO2, listOf(97.0))
        val steps = readings(HealthMetric.STEPS, listOf(5200.0, 6100.0, 4800.0, 5900.0, 6600.0, 5400.0, 6240.0))
        val sleep = readings(HealthMetric.SLEEP, listOf(410.0, 430.0, 395.0, 440.0, 425.0, 415.0, 430.0), quality = 85)
        val weight = readings(HealthMetric.WEIGHT, listOf(81.4))
        val water = readings(HealthMetric.WATER, listOf(250.0, 250.0, 250.0))
        return listOf(
            MetricDay(HealthMetric.BLOOD_PRESSURE, bp.last(), bp),
            MetricDay(HealthMetric.PULSE, pulse.last(), pulse),
            MetricDay(HealthMetric.SPO2, spo2.last(), spo2),
            MetricDay(HealthMetric.GLUCOSE, null, emptyList()),
            MetricDay(HealthMetric.WEIGHT, weight.last(), weight),
            MetricDay(HealthMetric.WATER, water.last(), water),
            MetricDay(HealthMetric.STEPS, steps.last(), steps),
            MetricDay(HealthMetric.SLEEP, sleep.last(), sleep),
        )
    }

    private fun shoot(
        name: String,
        days: List<MetricDay>,
        pressure: List<Usual>,
    ) {
        captureRoboImage(java.io.File("src/test/screenshots/$name.png")) {
            ClaventTheme(AppSettings.Theme.DARK) {
                Column(
                    Modifier
                        .background(Cp.colors.bgBase)
                        .width(411.dp)
                        .padding(horizontal = Space.page, vertical = Space.sm),
                ) {
                    todaySections(days, InMemoryHealthRepo(), HealthNow(zone, now, pressure), { m ->
                        if (m == HealthMetric.STEPS) 8000.0 else null
                    }, {})
                }
            }
        }
    }

    @Test fun todaySectionsDark() {
        shoot("health-today", days(), listOf(Usual(114.0, 111.2, 117.4, 24), Usual(86.0, 83.2, 89.4, 24)))
    }

    /** Four recorded days of seven and no ten days behind them: gaps stay empty, and no range is claimed. */
    @Test fun weekWithGapsDark() {
        val all = readings(HealthMetric.BLOOD_PRESSURE, listOf(112.0, 116.0, 111.0, 118.0, 114.0, 113.0, 115.0))
        val some = all.filterIndexed { i, _ -> i in setOf(0, 1, 3, 6) }
        shoot("health-week-gaps", listOf(MetricDay(HealthMetric.BLOOD_PRESSURE, some.last(), some)), emptyList())
    }
}
