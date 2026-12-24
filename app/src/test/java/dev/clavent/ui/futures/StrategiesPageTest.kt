package dev.clavent.ui.futures

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.futures.StrategyWorkshop
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.Locale
import java.util.TimeZone

/** The strategies pages over a made-up workshop, in both themes. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = dev.clavent.ui.ScreenshotTestApplication::class, qualifiers = "tr-w360dp-h1750dp-xhdpi")
class StrategiesPageTest {
    private val locale = Locale.getDefault()
    private val zone = TimeZone.getDefault()
    private val dark = AppSettings.Theme.DARK
    private val light = AppSettings.Theme.LIGHT
    private val idle = StrategyWorkshop.State.Idle
    private val actions = StrategyActions({}, {}, {}, {})

    @Before fun fixLocale() {
        Locale.setDefault(Locale.forLanguageTag("tr-TR"))
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"))
    }

    @After fun restoreLocale() {
        Locale.setDefault(locale)
        TimeZone.setDefault(zone)
    }

    @Test fun listDark() = shot("strategies-dark", dark) { StrategiesPage(StrategySamples.board, idle, null, true, actions) }

    @Test fun listLight() = shot("strategies-light", light) { StrategiesPage(StrategySamples.board, idle, null, true, actions) }

    @Test
    @Config(qualifiers = "tr-w360dp-h800dp-xhdpi")
    fun firstRun() = shot("strategies-first-dark", dark) { StrategiesPage(StrategySamples.none, idle, null, true, actions) }

    @Test
    @Config(qualifiers = "tr-w360dp-h800dp-xhdpi")
    fun working() =
        shot("strategies-working-light", light) {
            StrategiesPage(StrategySamples.none, StrategyWorkshop.State.Working(0), StrategySamples.bench, true, actions)
        }

    @Test fun detailDark() = shot("strategy-detail-dark", dark) { StrategyDetailPage(StrategySamples.board.line("S4")!!, {}, {}) }

    @Test fun detailLight() = shot("strategy-detail-light", light) { StrategyDetailPage(StrategySamples.board.line("S5")!!, {}, {}) }

    @Test
    @Config(qualifiers = "tr-w360dp-h2250dp-xhdpi")
    fun raceListDark() = shot("strategies-race-dark", dark) { StrategiesPage(StrategySamples.raceBoard, idle, null, true, actions) }

    @Test fun raceLight() = shot("strategy-race-light", light) { StrategyDetailPage(StrategySamples.raceBoard.line("S6")!!, {}, {}) }

    @Test
    @Config(qualifiers = "en-w360dp-h1750dp-xhdpi")
    fun raceEnglish() = shot("strategy-race-en-dark", dark) { StrategyDetailPage(StrategySamples.raceBoard.line("S7")!!, {}, {}) }

    private fun shot(
        name: String,
        theme: AppSettings.Theme,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) { Box(Modifier.fillMaxSize().background(Cp.colors.bgBase)) { content() } }
    }
}
