package dev.clavent.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Ayarlar (maketler-13): the eight subjects, the one thing that waits, what a search finds, and the notebook. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1000dp-xhdpi")
class SettingsHomeShotsTest {
    private val details =
        mapOf(
            SettingsGroup.MODEL to "deepseek-v4.1-flash",
            SettingsGroup.ASK to "Yalnız ödemelerde sor",
            SettingsGroup.LOOK to "3 uygulamada senin kuralın geçerli",
            SettingsGroup.TELL to "23:00 ile 07:30 arası sessiz",
            SettingsGroup.TALK to "Kısa ve net, sana Deniz diyorum",
            SettingsGroup.LINKS to "Her şey çalışıyor.",
            SettingsGroup.APP to "Koyu, son yedek 12 Aralık 2026",
            SettingsGroup.ABOUT to "Sürüm 1.1.0",
        )

    private fun usual(
        trouble: SettingsTrouble? = null,
        paused: Boolean = false,
    ) = SettingsHomeUi(
        trouble,
        HOME_SUBJECTS.map {
            val cut = trouble != null && it == SettingsGroup.LINKS
            HomeRow(it, if (cut) "Shizuku kapalı" else details[it], warn = cut)
        },
        paused,
    )

    private fun shoot(
        name: String,
        title: Int = R.string.tab_settings,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/settings-$name.png")) {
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
    private fun Home(ui: SettingsHomeUi) = SettingsHomeView(ui, SettingsHomeActs()) { StitchSearchField("", {}) }

    @Test fun dark() = shoot("home-dark") { Home(usual()) }

    @Test fun light() = shoot("home-light", theme = AppSettings.Theme.LIGHT) { Home(usual()) }

    @Test
    @Config(qualifiers = "tr-w390dp-h1700dp-xhdpi", fontScale = 1.5f)
    fun large() = shoot("home-large") { Home(usual()) }

    @Test
    @Config(qualifiers = "tr-w390dp-h1200dp-xhdpi")
    fun waiting() =
        shoot("home-waiting") {
            val trouble =
                SettingsTrouble(
                    stringResource(R.string.links_cut_change),
                    stringResource(R.string.links_cannot, stringResource(R.string.links_cannot_change)),
                    stringResource(R.string.links_fix_change),
                ) {}
            Home(usual(trouble, paused = true))
        }

    @Test fun search() =
        shoot("home-search") {
            val hits =
                listOf(
                    SearchHit(SettingsPage.NOTIFICATIONS, null),
                    SearchHit(SettingsPage.CONVERSATION, R.string.set_speak),
                    SearchHit(SettingsPage.TELL, R.string.quiet_hours),
                )
            val live = mapOf(R.string.set_speak to LiveSetting(R.string.set_speak_desc, MutableStateFlow(true)) {})
            SettingsHomeView(usual(), SettingsHomeActs(), { SettingsFound("ses", hits, live, {}, {}) }) { StitchSearchField("ses", {}) }
        }

    private val book = NotebookUi(turns = 14, tokens = 412_000, done = AuditSummary(31, 28, 2), memories = 42, gaps = 3, tools = 2, helpers = 4)

    @Test fun notebook() = shoot("notebook", R.string.page_notes) { NotebookView(book) {} }

    @Test fun notebookLight() = shoot("notebook-light", R.string.page_notes, AppSettings.Theme.LIGHT) { NotebookView(book.copy(waiting = 1)) {} }
}
