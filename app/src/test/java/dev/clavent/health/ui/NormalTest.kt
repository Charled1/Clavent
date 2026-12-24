package dev.clavent.health.ui

import android.app.NotificationManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.health.DangerRun
import dev.clavent.health.DangerStage
import dev.clavent.health.HealthAlertNotifier
import dev.clavent.health.HealthMetric
import dev.clavent.health.InMemoryHealthRepo
import dev.clavent.health.MINUTE_MS
import dev.clavent.health.Measurement
import dev.clavent.health.MetricDay
import dev.clavent.health.Reading
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import kotlin.random.Random

/** ADR-0113 slices 0-2: the own normal out of cuff readings, and what the pages say about it. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w411dp-h2400dp-mdpi")
class NormalTest {
    private val zone = ZoneId.of("Europe/Istanbul")
    private val today = LocalDate.of(2026, 12, 23)
    private val now = at(0, 10)
    private val screen = ComposeRenderHarness()

    @After fun tearDown() = screen.dispose()

    private fun at(
        back: Int,
        hour: Int,
        minute: Int = 0,
    ) = today.minusDays(back.toLong()).atTime(LocalTime.of(hour, minute)).atZone(zone).toInstant().toEpochMilli()

    private fun row(
        metric: HealthMetric,
        back: Int,
        v: Double,
        v2: Double? = null,
        hour: Int = 8,
        source: String = "manual",
    ) = Measurement(metric = metric, takenAt = at(back, hour), reading = Reading(v, v2), source = source)

    private fun cuff(
        back: Int,
        v: Double,
        hour: Int = 8,
    ) = row(HealthMetric.BLOOD_PRESSURE, back, v, v - 47, hour)

    private fun of(rows: List<Measurement>) = normalOf(rows.first().metric, rows, now, zone)!!

    @Test fun `nine mornings make no range, ten do, and it is the hand-counted one`() {
        val ten = (1..10).map { cuff(it, 120.0 + it) }
        assertNull(of(ten.drop(1) + cuff(0, 125.0)).usual)
        val n = of(ten + cuff(0, 125.0))
        // 121…130: the tenth and the ninetieth of a hundred between the neighbours.
        assertEquals(121.9, n.usual!!.low, 1e-9)
        assertEquals(129.1, n.usual!!.high, 1e-9)
        assertEquals(DayTime.MORNING, n.time)
        assertEquals(125.0, n.today!!, 0.0)
        assertEquals(74.9, n.lower!!.low, 1e-9)
        assertTrue(n.rough)
    }

    @Test fun `a watch's pressure is in no range`() {
        val cuffs = (1..10).map { cuff(it, 120.0 + it) }
        val wrist = (0..10).map { row(HealthMetric.BLOOD_PRESSURE, it, 170.0, 100.0, 9, "FitCloud") }
        assertEquals(of(cuffs), of(cuffs + wrist))
        assertNull(normalOf(HealthMetric.BLOOD_PRESSURE, wrist, now, zone))
    }

    @Test fun `mornings and evenings do not mix`() {
        val rows = (1..12).flatMap { listOf(cuff(it, 130.0), cuff(it, 110.0, 21)) }
        val evening = normalOf(HealthMetric.BLOOD_PRESSURE, rows, at(0, 8), zone)!!
        assertEquals(DayTime.EVENING, evening.time)
        assertEquals(110.0, evening.usual!!.median, 1e-9)
        val morning = of(rows + cuff(0, 131.0))
        assertEquals(DayTime.MORNING, morning.time)
        assertEquals(12, morning.days.size)
    }

    private fun placed(v: Double) = of((1..11).map { cuff(it, 120.0 + it) } + cuff(0, v)).spot

    @Test fun `today is placed inside the own range`() {
        assertEquals(Spot.INSIDE, placed(126.0))
        assertEquals(Spot.HIGH_END, placed(129.0))
        assertEquals(Spot.HIGH, placed(140.0))
        assertEquals(Spot.LOW_END, placed(123.0))
        assertEquals(Spot.LOW, placed(110.0))
    }

    @Test fun `few steps in the morning are not few`() {
        val steps = (1..12).map { row(HealthMetric.STEPS, it, 6000.0 + 100 * it, hour = 22) }
        assertEquals(Spot.INSIDE, of(steps + row(HealthMetric.STEPS, 0, 640.0)).spot)
        assertEquals(Spot.HIGH, of(steps + row(HealthMetric.STEPS, 0, 9000.0)).spot)
    }

    @Test fun `every day lands in the mound, however far apart they lie`() {
        val wide = (1..30).map { cuff(it, 100.0 + it * 3) } + cuff(0, 60.5)
        val m = moundOf(of(wide))
        assertEquals(30, m.columns.sumOf { it.count })
        assertTrue("${m.columns.size}", m.columns.size <= 19)
        assertTrue(m.columns.any { it.inside } && m.columnOf(60.5) in m.columns.indices)
        val same = moundOf(of((1..30).map { row(HealthMetric.SPO2, it, 97.0) }))
        assertEquals(30, same.tallest)
        assertEquals(13, same.columns.size)
    }

    // -- the pages ---------------------------------------------------------------------------------------------------

    private fun many(): List<Measurement> {
        val r = java.util.Random(177)
        val skip = Random(5)
        return (1..56).filter { skip.nextFloat() > 0.2f }.map { cuff(it, Math.round(127.6 + 5.7 * r.nextGaussian()).toDouble()) }.sortedBy { it.takenAt } + cuff(0, 132.0)
    }

    private fun sleep() = (1..40).map { row(HealthMetric.SLEEP, it, 380.0 + it % 7 * 12) } + row(HealthMetric.SLEEP, 0, 305.0)

    private fun pulse() = (1..40).map { row(HealthMetric.PULSE, it, 60.0 + it % 9, source = "FitCloud") } + row(HealthMetric.PULSE, 0, 64.0, source = "FitCloud")

    private fun steps() = (1..40).map { row(HealthMetric.STEPS, it, 5000.0 + it % 9 * 400, hour = 22, source = "FitCloud") } + row(HealthMetric.STEPS, 0, 640.0, source = "FitCloud")

    private fun day(rows: List<Measurement>) = MetricDay(rows.first().metric, rows.maxBy { it.takenAt }, rows.filter { it.takenAt > at(6, 0) }.sortedBy { it.takenAt })

    private fun shoot(
        name: String,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        content: @androidx.compose.runtime.Composable () -> Unit,
    ) = captureRoboImage(java.io.File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) {
            Column(
                Modifier.background(Cp.colors.bgBase).width(411.dp).padding(horizontal = Space.page, vertical = Space.sm),
                verticalArrangement = Arrangement.spacedBy(Space.sm),
            ) { content() }
        }
    }

    private fun shootToday(
        name: String,
        theme: AppSettings.Theme,
        all: List<List<Measurement>>,
    ) = shoot(name, theme) {
        val normals = all.associate { it.first().metric to of(it) }
        todaySections(all.map(::day), InMemoryHealthRepo(), HealthNow(zone, now, normals = normals), { if (it == HealthMetric.STEPS) 8000.0 else null }, {})
    }

    private fun shootPage(
        name: String,
        rows: List<Measurement>,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
    ) = shoot(name, theme) { Column { MetricBody(MetricStory(rows.first().metric, rows.sortedBy { it.takenAt }, now, zone), {}) {} } }

    private fun full() = listOf(many(), pulse(), steps(), sleep())

    @Test fun todayDark() = shootToday("health-normal-dark", AppSettings.Theme.DARK, full())

    @Test fun todayLight() = shootToday("health-normal-light", AppSettings.Theme.LIGHT, full())

    @Test fun todayFew() = shootToday("health-normal-few", AppSettings.Theme.DARK, listOf(listOf(cuff(3, 129.0), cuff(2, 124.0), cuff(1, 133.0), cuff(0, 128.0))))

    @Test fun pageDark() = shootPage("health-metric-dark", many() + row(HealthMetric.BLOOD_PRESSURE, 0, 121.0, 79.0, 9, "FitCloud"))

    @Config(fontScale = 1.3f, qualifiers = "tr-w411dp-h2400dp-mdpi")
    @Test
    fun pageLarge() = shootPage("health-metric-large", many(), AppSettings.Theme.LIGHT)

    @Test fun pageFew() = shootPage("health-metric-few", listOf(cuff(3, 129.0), cuff(2, 124.0), cuff(1, 133.0), cuff(0, 128.0)))

    @Test fun pageSleep() = shootPage("health-metric-sleep", sleep())

    @Test fun dangerCards() =
        shoot("health-danger") {
            val high = Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = now, reading = Reading(184.0, 112.0), source = "manual")
            DangerCard(DangerNow(high, DangerRun(1, listOf(now)))) {}
            DangerCard(DangerNow(high, DangerRun(1, listOf(now - 12 * MINUTE_MS, now - 6 * MINUTE_MS, now)))) {}
        }

    @Test fun `two numbers and one tap record a pressure`() {
        val saved = mutableListOf<Reading>()
        val page = screen.render { MetricBody(MetricStory(HealthMetric.BLOOD_PRESSURE, many(), now, zone), {}) { saved += it } }
        screen.type(page, "Büyük tansiyon", "128")
        screen.type(page, "Küçük tansiyon", "82")
        screen.click(page, "Kaydet")
        assertEquals(listOf(Reading(128.0, 82.0)), saved)
    }

    @Test fun `the first sentence names what is outside too`() {
        val all = full().associate { it.first().metric to of(it) }
        val page = screen.render { OwnNormal(all) }
        screen.assertTextShown(page, "Tansiyonun kendi normalinde. Uykun bandının altında.")
    }

    @Test fun `the lock screen shows no value, and the third one says call`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val notifier = HealthAlertNotifier(context)
        val high = Measurement(metric = HealthMetric.BLOOD_PRESSURE, takenAt = now, reading = Reading(184.0, 112.0), source = "manual")
        notifier.danger(high, DangerStage.CALL)
        val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
        val n = manager.allNotifications.single()
        assertEquals(HealthAlertNotifier.DANGER_CHANNEL, n.channelId)
        assertTrue(n.extras.getCharSequence("android.title").toString().contains("doktorunu ara"))
        assertNotNull(n.publicVersion)
        assertTrue("184" !in n.publicVersion.extras.getCharSequence("android.title").toString())
        notifier.quiet(HealthMetric.BLOOD_PRESSURE)
        assertTrue(manager.allNotifications.isEmpty())
    }
}
