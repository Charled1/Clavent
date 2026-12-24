package dev.clavent.health.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.health.FoundNews
import dev.clavent.health.FoundState
import dev.clavent.settings.AppSettings
import dev.clavent.signal.Move
import dev.clavent.signal.PairDays
import dev.clavent.signal.Pairing
import dev.clavent.signal.Stats
import dev.clavent.signal.Twice
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import kotlin.random.Random
import kotlin.random.asJavaRandom

/** ADR-0113 slice 6 on the screen. Made-up values. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w411dp-h2400dp-mdpi", application = ScreenshotTestApplication::class)
class FoundPageTest {
    private val screen = ComposeRenderHarness()
    private val today = LocalDate.of(2026, 12, 24)

    @After fun tearDown() = screen.dispose()

    private fun values(
        seed: Int,
        n: Int,
        middle: Double,
        spread: Double,
    ): List<Double> = Random(seed).asJavaRandom().let { g -> List(n) { (middle + spread * g.nextGaussian()).toInt().toDouble() } }

    private fun pair(
        cause: String,
        effect: String,
        low: List<Double>,
        high: List<Double>,
        middle: Double,
    ): PairDays {
        val days = (1..84).shuffled(Random(2)).take(low.size + high.size).map { today.minusDays(it.toLong()) }
        return PairDays(Twice.PAIRS.first { it.cause == cause && it.effect == effect }, days, -0.5, middle, low, high)
    }

    private val nights = pair("sleep", "blood_pressure", values(3, 19, 132.0, 4.8), values(5, 22, 126.0, 4.8), 400.0)

    private fun p(i: Int): Pairing = Twice.PAIRS[i]

    private fun shoot(
        name: String,
        s: FoundState,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
    ) = captureRoboImage(java.io.File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) {
            Column(Modifier.background(Cp.colors.bgBase).width(411.dp).padding(horizontal = Space.page, vertical = Space.sm)) {
                FoundRow(FoundNews(link = s.links.firstOrNull()).takeIf { s.links.isNotEmpty() }) {}
                FoundBody(s, {}, {})
            }
        }
    }

    private val full =
        FoundState(today, listOf(nights), emptyList(), listOf(p(4)), listOf(p(6) to 11), listOf(p(3) to 44))

    @Test fun link() = shoot("health-found", full)

    @Test fun linkLight() = shoot("health-found-light", full, AppSettings.Theme.LIGHT)

    @Test fun moved() =
        shoot(
            "health-found-move",
            FoundState(
                today,
                listOf(pair("stress", "sleep", values(8, 24, 440.0, 38.0), values(9, 15, 395.0, 40.0), 5.0)),
                listOf(Move("pulse", 62.0, 69.4, 14)),
                emptyList(),
                emptyList(),
                emptyList(),
                listOf("move:steps", p(0).key),
            ),
        )

    @Test fun early() = shoot("health-found-early", FoundState(today, emptyList(), emptyList(), emptyList(), Twice.PAIRS.mapIndexed { i, p -> p to 19 - 2 * i }, emptyList()))

    @Test
    fun `the sentence begins with the short nights and with the stressful days`() {
        val said = mutableListOf<String>()
        val stress = pair("stress", "sleep", List(15) { 440.0 }, List(14) { 403.0 }, 5.0)
        val steps = pair("steps", "sleep", List(15) { 440.0 }, List(14) { 439.0 }, 6_000.0)
        val flat = pair("sleep", "blood_pressure", List(14) { 132.0 }, List(14) { 126.0 }, 400.0)
        screen.render { listOf(flat, stress, steps).forEach { said += linkSentence(it) } }
        assertEquals(
            listOf(
                "Kısa gecelerin ardından sabah tansiyonun 6 kadar daha yüksek.",
                "Stresli günlerin ardından uykun 35 dakika kadar daha kısa.",
                "Az yürüdüğün günlerin ardından uykun biraz daha uzun.",
            ),
            said.take(3),
        )
        assertEquals(stress.high, stress.named())
        assertEquals(flat.low, flat.named())
    }

    @Test
    fun `the ruler keeps every day and never grows past its rows`() {
        val wild = pair("sleep", "blood_pressure", values(3, 19, 132.0, 4.8) + 190.0, values(5, 22, 126.0, 4.8) + 90.0, 400.0)
        listOf(nights, wild).forEach { l ->
            val t = twinOf(l.named(), l.other(), l.pairing.effect)
            assertEquals(l.low.size, t.rows.sumOf { it.named })
            assertEquals(l.high.size, t.rows.sumOf { it.other })
            assertTrue("${t.rows.size}", t.rows.size <= 20)
            assertTrue(t.at(Stats.median(l.low)) in 0.0..t.rows.size.toDouble())
        }
    }
}
