package dev.clavent.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.automation.WakeSummary
import dev.clavent.budget.ui.MoneySection
import dev.clavent.mcp.AgentReport
import dev.clavent.mcp.AgentWork
import dev.clavent.mcp.WorkOutcome
import dev.clavent.perf.MemorySnapshot
import dev.clavent.perf.ToolLatencyStat
import dev.clavent.policy.ScreenDayCounters
import dev.clavent.settings.AppSettings
import dev.clavent.ui.settings.AgentPerformanceBlock
import dev.clavent.ui.settings.DiagGo
import dev.clavent.ui.settings.DiagLayer
import dev.clavent.ui.settings.DiagPillTone
import dev.clavent.ui.settings.EngineSaid
import dev.clavent.ui.settings.EngineStand
import dev.clavent.ui.settings.LayersSection
import dev.clavent.ui.settings.NanoPanel
import dev.clavent.ui.settings.PerfBaseline
import dev.clavent.ui.settings.PerfBaselineBlock
import dev.clavent.ui.settings.ScreenCountersBlock
import dev.clavent.ui.settings.WakeCountersBlock
import dev.clavent.ui.settings.parseDiagLine
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Diagnostics: the engine, the work and the ways to the phone in sentences; everything else opens when asked. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1900dp-xhdpi")
class DiagnosticsPageTest {
    private val screen = ComposeRenderHarness()

    @After fun tearDown() = screen.dispose()

    private val now = 1_766_200_000_000L

    private fun work(
        count: Int,
        outcome: WorkOutcome,
        why: String? = null,
    ) = List(count) {
        AgentWork(
            id = "$outcome-$why-$it", at = now - 2 * 86_400_000L, task = false, provider = "acme", model = "deepseek-v4.1-flash",
            outcome = outcome, why = why, ms = 38_000L + it * 1_000, thinkMs = 24_000, toolMs = 9_000, userMs = 3_000,
            calls = 6, failed = if (why == null) 0 else 1, tokens = 21_000,
        )
    }

    private val report =
        AgentReport.of(
            work(34, WorkOutcome.OK) + work(3, WorkOutcome.DOUBT, "unproven") + work(2, WorkOutcome.FAILED, "loop") + work(1, WorkOutcome.FAILED, "cut") + work(3, WorkOutcome.USER, "stopped"),
            now,
        )

    private val wakes = WakeSummary(todayWakes = 12, todayAlarms = 9, todayRuns = 3, todaySkips = 1, windowRuns = 21, windowFailures = 1, failurePercent = 5, batteryMin = 18, batteryMax = 96)
    private val looks = ScreenDayCounters(looks = 8, actions = 5, redactions = 2, refusedLocked = 2)
    private val base = PerfBaseline(820, 760, MemorySnapshot(310, 240), 1.4, null, null, listOf(ToolLatencyStat("screen_look", 14, 640, 2_900)))
    private val log =
        listOf("12-23 14:18:30 [engine] setup finished", "12-23 14:22:01 [policy] gate=allow action=read_notif").mapNotNull(::parseDiagLine)

    @Composable
    private fun Page(
        stand: EngineStand,
        crashes: List<Pair<String, String>>,
        shizuku: DiagLayer,
        onClear: () -> Unit = {},
    ) {
        EngineSaid(stand, crashes, giveUpAt = 3, auditFailures = 0) { DiagGo(stringResource(R.string.engine_repair)) {} }
        AgentPerformanceBlock(report)
        LayersSection(
            listOf(
                shizuku,
                DiagLayer(stringResource(R.string.perm_a11y), stringResource(R.string.notify_on), DiagPillTone.SUCCESS),
                DiagLayer(stringResource(R.string.phone_self_title), stringResource(R.string.setup_selfadb_status_unpaired), DiagPillTone.NEUTRAL),
            ),
        )
        ReportSection(ready = true, onCopy = {}, onShare = {}, onRefresh = {})
        MoneySection(stringResource(R.string.diag_details)) {
            WakeCountersBlock(wakes)
            ScreenCountersBlock(looks)
            PerfBaselineBlock(base)
            LogFold(log, onClear)
            NanoPanel()
        }
    }

    @Composable
    private fun Calm() = Page(EngineStand.WORKING, emptyList(), DiagLayer("Shizuku", stringResource(R.string.diag_layer_connected), DiagPillTone.SUCCESS))

    @Composable
    private fun Fallen() =
        Page(
            EngineStand.GAVE_UP,
            listOf("21:38:02" to "OOM, node heap", "21:39:40" to "SIGKILL", "21:40:11" to "SIGKILL"),
            DiagLayer("Shizuku", stringResource(R.string.diag_shizuku_down), DiagPillTone.WARN),
        )

    private fun shoot(
        name: String,
        theme: AppSettings.Theme,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) {
            Surface(Modifier.page(), color = pageGround, contentColor = Cp.colors.labelPrimary) {
                Column {
                    CpTopBar(stringResource(R.string.tab_diag))
                    Column(Modifier.padding(horizontal = Space.page)) { content() }
                }
            }
        }
    }

    @Test fun dark() = shoot("diagnostics-dark", AppSettings.Theme.DARK) { Calm() }

    @Test fun light() = shoot("diagnostics-light", AppSettings.Theme.LIGHT) { Fallen() }

    @Test
    @Config(fontScale = 1.5f, qualifiers = "en-w390dp-h3000dp-xhdpi")
    fun large() = shoot("diagnostics-large", AppSettings.Theme.DARK) { Fallen() }

    @Test fun `the counters open where they stand and close again`() {
        val page = screen.render { Column { Calm() } }
        val battery = "Pil aralığı, son 7 günde"
        screen.assertTextGone(page, battery)
        screen.click(page, "Ne sıklıkta uyanıyorum")
        screen.assertTextShown(page, battery)
        screen.assertTextShown(page, "%18–96")
        screen.click(page, "Ne sıklıkta uyanıyorum")
        screen.assertTextGone(page, battery)
    }

    @Test fun `only the refusals that happened are listed`() {
        val page = screen.render { Column { ScreenCountersBlock(looks) } }
        screen.click(page, "Ekrana ne kadar bakıyorum")
        screen.assertTextShown(page, "Bakmadım, telefon kilitliydi")
        screen.assertTextGone(page, "Dokunmadım, finans uygulamasıydı")
    }

    @Test fun `the log is cleared from inside the log`() {
        var cleared = 0
        val page = screen.render { Column { LogFold(log) { cleared++ } } }
        screen.assertTextGone(page, "Günlüğü temizle")
        screen.click(page, "Günlük")
        screen.assertTextShown(page, "gate=allow action=read_notif")
        screen.click(page, "Günlüğü temizle")
        assertEquals(1, cleared)
    }

    @Test fun `an engine that keeps stopping says how often and when it will be left alone`() {
        val page = screen.render { Column { EngineSaid(EngineStand.WORKING, listOf("21:38:02" to "SIGKILL"), 3, 0) {} } }
        screen.assertTextShown(page, "Son beş dakikada 1 kez kendiliğinden durdu. 3 kez olursa yeniden başlatmayı bırakırım.")
    }
}
