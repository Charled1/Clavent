package dev.clavent.ui.chat

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.chat.JobInfo
import dev.clavent.chat.SubagentRow
import dev.clavent.chat.buildAgentTree
import dev.clavent.engine.AgentLimits
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Yardımcılar (maketler-8): everyone on one line of time, while they work and once they are through. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1000dp-xhdpi")
class AgentTreeScreenshotTest {
    private val now = 10_000_000L

    private fun at(second: Int) = now - (48 - second) * 1000L

    private val calendar =
        SubagentRow(
            "s1", "Takvime bakan", false, 1, parentId = "root", startedAt = at(0), finishedAt = at(15), toolCount = 4, tokens = 6_200,
            result = "Cuma akşamı ve pazar bütün gün boşsun.",
        )

    private val working =
        buildAgentTree(
            listOf(JobInfo("j1", "bash", "Rapor dosyasını hazırlayan", at(30), JobInfo.RUNNING, null, null)),
            listOf(
                calendar,
                SubagentRow("s2", "Bütçeye bakan", true, 1, parentId = "root", startedAt = at(3), toolCount = 7, currentTool = "mcp__phone__budget_outlook", tokens = 9_400),
                SubagentRow("s3", "Yol tarifi arayan", true, 2, parentId = "s2", startedAt = at(17), toolCount = 2, currentTool = "web_search"),
            ),
        )

    private val over =
        buildAgentTree(
            emptyList(),
            listOf(
                calendar,
                SubagentRow("s2", "Hava durumuna bakan", false, 1, parentId = "root", tokens = 1_100),
                SubagentRow("s3", "Yol tarifi arayan", false, 1, parentId = "root", activity = "failed", startedAt = at(17), finishedAt = at(48), toolCount = 9, tokens = 12_000),
            ),
        )

    private fun shoot(
        name: String,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/helpers-$name.png")) {
        ClaventTheme(theme) { Surface(Modifier.page(), color = pageGround, contentColor = Cp.colors.labelPrimary) { content() } }
    }

    @Test fun dark() = shoot("dark") { AgentTreeContent(working, now, limits = AgentLimits()) }

    @Test fun light() = shoot("light", AppSettings.Theme.LIGHT) { AgentTreeContent(working, now, limits = AgentLimits()) }

    @Test
    @Config(qualifiers = "tr-w390dp-h1500dp-xhdpi", fontScale = 1.5f)
    fun large() = shoot("large") { AgentTreeContent(working, now) }

    @Test fun over() = shoot("over") { AgentTreeContent(over, now) }

    @Test
    @Config(qualifiers = "tr-w390dp-h500dp-xhdpi")
    fun none() = shoot("none") { AgentTreeContent(buildAgentTree(emptyList(), emptyList()), now) }
}
