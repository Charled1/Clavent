package dev.clavent.health.ui

import android.app.Notification
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.health.InMemoryHealthRepo
import dev.clavent.health.MemoryHealthPrefs
import dev.clavent.health.MemoryTrialStore
import dev.clavent.health.Trial
import dev.clavent.health.TrialAsk
import dev.clavent.health.TrialDesk
import dev.clavent.health.TrialEnd
import dev.clavent.health.TrialMath
import dev.clavent.health.TrialMemory
import dev.clavent.health.TrialNotifier
import dev.clavent.health.TrialOutcome
import dev.clavent.health.TrialReceiver
import dev.clavent.health.TrialSetup
import dev.clavent.health.TrialState
import dev.clavent.health.TrialTopic
import dev.clavent.health.TrialView
import dev.clavent.settings.AppSettings
import dev.clavent.signal.Pairing
import dev.clavent.signal.Twice
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.time.ZoneId
import kotlin.random.Random
import kotlin.random.asJavaRandom

/** ADR-0113 slice 7 on the screen and in the notifications. Made-up values. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w411dp-h2400dp-mdpi", application = ScreenshotTestApplication::class)
class TrialPageTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val first = LocalDate.of(2026, 12, 7)

    private fun shoot(
        name: String,
        s: TrialState,
        dark: Boolean = true,
        tracked: Boolean = true,
    ) = captureRoboImage(java.io.File("src/test/screenshots/$name.png")) {
        ClaventTheme(if (dark) AppSettings.Theme.DARK else AppSettings.Theme.LIGHT) {
            Column(Modifier.background(Cp.colors.bgBase).width(411.dp).padding(horizontal = Space.page, vertical = Space.sm)) {
                TrialRow(s) {}
                TrialBody(s, null, { tracked }, TrialActions())
            }
        }
    }

    private fun trial(
        setup: TrialSetup = TrialSetup(),
        order: List<Boolean> = listOf(false, true, true, false),
    ) = Trial(setup, order, order.indices.map { first.plusDays(7L * it) })

    private fun over(
        effect: Double,
        spread: Double,
        setup: TrialSetup = TrialSetup(),
        skip: Int = 0,
    ): TrialView {
        val t = trial(setup)
        val r = Random(4).asJavaRandom()
        val base = if (setup.outcome == TrialOutcome.SLEEP) 400.0 else 132.0
        val weeks = t.order.mapIndexed { k, on -> on to List(7) { i -> (base + spread * r.nextGaussian() + if (on) effect else 0.0).takeIf { k != 2 || i >= skip } } }
        val measured = weeks.flatMapIndexed { k, (_, l) -> l.mapIndexedNotNull { i, v -> v?.let { t.starts[k].plusDays(i.toLong()) } } }.toSet()
        return TrialView(t, first.plusDays(30), measured, TrialMath.judge(weeks, setup.outcome))
    }

    private fun state(
        running: TrialView? = null,
        past: List<TrialView> = emptyList(),
        draft: TrialSetup? = null,
        fresh: Boolean = false,
    ) = TrialState(TrialMemory(draft, fresh), running?.today ?: first.plusDays(30), running, past)

    private fun running(day: Long): TrialView {
        val t = trial()
        val gone = listOf(3L, 11L)
        return TrialView(t, first.plusDays(day), (0 until day).filter { it !in gone }.map { first.plusDays(it) }.toSet())
    }

    @Test fun setup() = shoot("health-trial-setup", state(draft = TrialSetup(), fresh = true))

    @Test fun `setup light`() = shoot("health-trial-setup-light", state(draft = TrialSetup(TrialTopic.WATER, 1_500, 8, TrialOutcome.PRESSURE, true)), dark = false)

    @Test fun `setup untracked`() = shoot("health-trial-untracked", state(draft = TrialSetup(weeks = 2, outcome = TrialOutcome.SLEEP)), tracked = false)

    @Test fun running() = shoot("health-trial-running", state(running(16), draft = TrialSetup(TrialTopic.COFFEE)))

    @Test fun `running light`() = shoot("health-trial-running-light", state(running(16)), dark = false)

    @Test fun helped() = shoot("health-trial-helped", state(past = listOf(over(-9.0, 5.0), over(0.0, 2.0, TrialSetup(TrialTopic.WALK)))))

    @Test fun `helped light`() = shoot("health-trial-helped-light", state(past = listOf(over(-9.0, 5.0))), dark = false)

    @Test fun same() = shoot("health-trial-same", state(past = listOf(over(0.0, 3.0))))

    @Test fun unsure() = shoot("health-trial-unsure", state(past = listOf(over(2.0, 8.0))))

    @Test fun few() = shoot("health-trial-few", state(past = listOf(over(-9.0, 5.0, skip = 4))))

    @Test fun danger() = shoot("health-trial-danger", state(past = listOf(TrialView(trial().copy(end = TrialEnd.DANGER, seen = true), first.plusDays(30), emptySet()))))

    @Test fun none() = shoot("health-trial-none", state())

    @Test
    fun `a pair that can be tried becomes a trial`() {
        assertEquals(TrialSetup(TrialTopic.BEDTIME), trialOf(Pairing("sleep", "blood_pressure", 0)))
        assertNull("nobody switches stress off", trialOf(Pairing("stress", "sleep", 1)))
        Twice.PAIRS.mapNotNull(::trialOf).forEach { assertEquals(true, it.valid) }
    }

    @Test
    fun `the notifications say what to do and never a value`() =
        runBlocking {
            val store = MemoryTrialStore()
            val desk = TrialDesk(InMemoryHealthRepo(), MemoryHealthPrefs(), store, { first.atTime(12, 0).atZone(ZONE).toInstant().toEpochMilli() }, ZONE, coin = { true })
            val n = TrialNotifier(context, desk)

            fun said(ask: TrialAsk) = n.notification(ask).let { listOf(it.extras.getString(Notification.EXTRA_TITLE), it.extras.getString(Notification.EXTRA_TEXT)) }
            assertEquals(listOf("Bu gece en geç 23:30 gibi yat", "3. gün."), said(TrialAsk.Cue(TrialSetup(), true, 3)))
            assertEquals(listOf("Bu hafta eskisi gibi yaşa", "8. gün."), said(TrialAsk.Cue(TrialSetup(), false, 8)))
            assertEquals("Bugün 1,5 litre su iç", said(TrialAsk.Cue(TrialSetup(TrialTopic.WATER, 1_500), true, 1))[0])
            assertEquals("Dün yeni düzene uydun mu?", said(TrialAsk.Check(TrialSetup(), true, first, 2))[1])
            val asked = n.notification(TrialAsk.Check(TrialSetup(), false, first, 2))
            assertEquals(listOf("Evet", "Hayır"), asked.actions.map { it.title.toString() })
            assertEquals(Notification.VISIBILITY_PRIVATE, asked.visibility)
            assertEquals(listOf("Denemen bitti", "Sonucuna bak"), said(TrialAsk.Result))

            desk.draft(TrialSetup())
            desk.start()
            TrialReceiver.handle(n, TrialReceiver.NO, "$first")
            TrialReceiver.handle(n, TrialReceiver.YES, "yesterday")
            assertEquals(mapOf(first to false), store.read().trials.single().done)
        }

    @Test
    fun `the doctor reads what was tried and both averages`() {
        val line = trialLine(context, over(-9.0, 5.0))!!
        assertEquals("En geç 23:30 gibi yatmak, 4 haftalık deneme. Sabah tansiyonunun ortalaması yeni düzende", line.substringBefore(" 1"))
        assertNull(trialLine(context, over(-9.0, 5.0, skip = 4)))
        assertNull(trialLine(context, running(9)))
    }

    private companion object {
        val ZONE: ZoneId = ZoneId.of("Europe/Istanbul")
    }
}
