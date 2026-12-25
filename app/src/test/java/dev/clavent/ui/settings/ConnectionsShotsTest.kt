package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.selfadb.PrivilegedBackendChoice
import dev.clavent.settings.AppSettings
import dev.clavent.settings.HealthInputs
import dev.clavent.setup.SetupInputs
import dev.clavent.setup.SetupStep
import dev.clavent.setup.ShizukuSetup
import dev.clavent.setup.setupView
import dev.clavent.setup.shizukuChecklist
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.setup.SetupCheckLine
import dev.clavent.ui.setup.SetupConsentCard
import dev.clavent.ui.setup.SetupPageView
import dev.clavent.ui.setup.SetupSelfAdbSection
import dev.clavent.ui.setup.StepActions
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Bağlantılar and İlk kurulum (maketler-8): the same drawing whole, cut and being made. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h844dp-xhdpi")
class ConnectionsShotsTest {
    private val fine = HealthInputs(engineReady = true, accessibility = true, privileged = true, notificationListener = true, batteryUnrestricted = true)
    private val cut = fine.copy(privileged = false, shizuku = ShizukuSetup.NOT_RUNNING)

    private fun shoot(
        name: String,
        title: Int,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) {
            Surface(Modifier.page(), color = pageGround, contentColor = Cp.colors.labelPrimary) {
                Column {
                    CpTopBar(stringResource(title))
                    Column(Modifier.padding(horizontal = Space.page, vertical = Space.sm)) { content() }
                }
            }
        }
    }

    @Composable
    private fun Links(health: HealthInputs) = LinksView(LinksUi(health, PrivilegedBackendChoice.SHIZUKU_ONLY, 1, 1, null), LinksActs())

    @Test fun drawing() = shoot("links-drawing", R.string.page_all_links) { LinksDrawing(linkLines(cut, "deepseek-v4.1-flash")) }

    @Test fun cutDark() = shoot("links-cut-dark", R.string.page_links) { Links(cut) }

    @Test fun cutLight() = shoot("links-cut-light", R.string.page_links, AppSettings.Theme.LIGHT) { Links(cut) }

    @Test fun fine() = shoot("links-fine", R.string.page_links) { Links(fine) }

    @Test
    @Config(qualifiers = "tr-w390dp-h1400dp-xhdpi", fontScale = 1.5f)
    fun large() = shoot("links-large", R.string.page_links) { Links(cut.copy(notificationListener = false, batteryUnrestricted = false)) }

    @Composable
    private fun Setup(
        model: Boolean,
        skipped: Set<SetupStep> = emptySet(),
    ) {
        val view = setupView(SetupInputs(model, ShizukuSetup.NOT_RUNNING, background = false, accessibility = false), skipped, null)
        SetupPageView(view, "OpenCode Go".takeIf { model }, {}, {}) { step ->
            if (step == SetupStep.SHIZUKU) {
                shizukuChecklist(installed = true, devOptions = true, wirelessDebug = false, ShizukuSetup.NOT_RUNNING).forEach { (check, ok) -> SetupCheckLine(check, ok) }
            }
            StepActions(step, ShizukuSetup.NOT_RUNNING, {}, {})
            if (step == SetupStep.SHIZUKU) {
                SetupConsentCard(checked = false, onCheckedChange = {})
                SetupSelfAdbSection()
            }
        }
    }

    @Test
    @Config(qualifiers = "tr-w390dp-h1200dp-xhdpi")
    fun setupDark() = shoot("setup-shizuku-dark", R.string.setup_title) { Setup(model = true) }

    @Test
    @Config(qualifiers = "tr-w390dp-h1200dp-xhdpi")
    fun setupLight() = shoot("setup-shizuku-light", R.string.setup_title, AppSettings.Theme.LIGHT) { Setup(model = true) }

    @Test fun setupFirst() = shoot("setup-first", R.string.setup_title) { Setup(model = false) }

    @Test fun setupLast() = shoot("setup-last", R.string.setup_title) { Setup(model = true, skipped = setOf(SetupStep.SHIZUKU)) }
}
