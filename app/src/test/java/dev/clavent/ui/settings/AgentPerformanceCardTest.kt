package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.mcp.AgentReport
import dev.clavent.mcp.AgentWork
import dev.clavent.mcp.WorkOutcome
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The agent's real work on Diagnostics (ADR-0084), in both themes and before there is any. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h844dp")
class AgentPerformanceCardTest {
    private val now = 1_766_200_000_000L
    private val day = 24 * 60 * 60 * 1000L

    @Suppress("LongParameterList") // Each line of [busy] names only what differs.
    private fun work(
        count: Int,
        outcome: WorkOutcome,
        model: String,
        why: String? = null,
        failed: Int = 0,
        age: Int = 2,
    ) = List(count) {
        AgentWork(
            id = "$model-$outcome-$it-$why-$age", at = now - age * day, task = false, provider = "acme", model = model,
            outcome = outcome, why = why, ms = 38_000L + it * 1_000, thinkMs = 24_000, toolMs = 9_000, userMs = 3_000,
            calls = 6, failed = failed, tokens = 21_000, steps = 5, outTokens = 900, cachedTokens = 17_000,
        )
    }

    private val busy =
        work(14, WorkOutcome.OK, "deepseek-chat") + work(16, WorkOutcome.OK, "deepseek-chat", age = 12) +
            work(5, WorkOutcome.OK, "gpt-6.3-astra", failed = 1) +
            work(3, WorkOutcome.DOUBT, "deepseek-chat", "unproven", failed = 1) +
            work(2, WorkOutcome.FAILED, "gpt-6.3-astra", "loop", failed = 2) +
            work(1, WorkOutcome.FAILED, "deepseek-chat", "cut") +
            work(3, WorkOutcome.USER, "deepseek-chat", "stopped")

    private fun shot(
        name: String,
        theme: AppSettings.Theme,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) {
            Box(Modifier.width(390.dp).page().padding(Space.page)) {
                Column(verticalArrangement = Arrangement.spacedBy(Space.md)) { content() }
            }
        }
    }

    @Test fun dark() = shot("settings-agent-performance-dark", AppSettings.Theme.DARK) { AgentPerformanceBlock(AgentReport.of(busy, now)) }

    @Test fun light() = shot("settings-agent-performance-light", AppSettings.Theme.LIGHT) { AgentPerformanceBlock(AgentReport.of(busy, now)) }

    @Test fun nothingYet() = shot("settings-agent-performance-empty", AppSettings.Theme.DARK) { AgentPerformanceBlock(AgentReport.of(emptyList(), now)) }

    @Test fun `diagnostics shows it and settings search finds it`() {
        assertTrue(File("src/main/java/dev/clavent/ui/DiagnosticsScreen.kt").readText().contains("AgentPerformanceSection(app, refresh)"))
        assertTrue(R.string.agent_perf_title in SETTINGS_ITEMS.getValue(SettingsPage.DIAGNOSTICS))
    }
}
