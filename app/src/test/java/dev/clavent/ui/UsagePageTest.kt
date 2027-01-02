package dev.clavent.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.settings.AppSettings
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.CpTopBar
import dev.clavent.ui.theme.Space
import dev.clavent.ui.theme.page
import dev.clavent.ui.theme.pageGround
import dev.clavent.usage.ModelUse
import dev.clavent.usage.UsageStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import java.time.ZoneId

/** Usage: today in a sentence, two weeks as days one can touch, and the models they went to. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1100dp-xhdpi")
class UsagePageTest {
    private val screen = ComposeRenderHarness()

    @After fun tearDown() = screen.dispose()

    private val tokens = listOf(0L, 64_000, 118_000, 0, 32_000, 210_000, 96_000, 41_000, 0, 0, 152_000, 88_000, 173_000, 42_000)

    private val used =
        UsagePageUi(
            tokens.mapIndexed { i, n -> UsageDayUi(LocalDate.of(2026, 12, 10).plusDays(i.toLong()), if (n == 0L) 0 else (n / 9_000).toInt(), n) },
            listOf(
                ModelUse("deepseek-v4.1-flash", 74, 688_000),
                ModelUse("glm-5.3", 21, 214_000),
                ModelUse("grok-4.7", 9, 96_000),
                ModelUse("kimi-k2", 2, 11_000),
                ModelUse("qwen-3.5", 2, 4_000),
                ModelUse("mimo-2", 1, 2_000),
                ModelUse("minimax-m3", 1, 1_000),
            ),
        )

    @Composable
    private fun Page(ui: UsagePageUi) {
        Column {
            CpTopBar(stringResource(R.string.settings_usage))
            Column(Modifier.padding(horizontal = Space.page)) { UsagePage(ui) {} }
        }
    }

    private fun shoot(
        name: String,
        theme: AppSettings.Theme,
        ui: UsagePageUi,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) { Surface(Modifier.page(), color = pageGround, contentColor = Cp.colors.labelPrimary) { Page(ui) } }
    }

    @Test fun dark() = shoot("usage-dark", AppSettings.Theme.DARK, used)

    @Test fun light() = shoot("usage-light", AppSettings.Theme.LIGHT, used)

    @Test
    @Config(fontScale = 1.5f, qualifiers = "en-w390dp-h1700dp-xhdpi")
    fun large() = shoot("usage-large", AppSettings.Theme.DARK, used)

    @Test fun `a touched day says itself in place of the busiest`() {
        val page = screen.render { UsagePage(used) {} }
        screen.assertTextShown(page, "Bugün 42K kullanım birimi harcadım.")
        screen.assertTextShown(page, "En çok 15 Aralık salı: 210K kullanım birimi, 23 tur")
        screen.click(page, "13 Aralık pazar: hiç çalışmadım")
        screen.assertTextShown(page, "13 Aralık pazar: hiç çalışmadım")
        screen.assertTextGone(page, "En çok 15 Aralık salı: 210K kullanım birimi, 23 tur")
    }

    @Test fun `without use there is no drawing, and the way to the limits is still there`() {
        var models = 0
        val page = screen.render { UsagePage(UsagePageUi(used.days.map { it.copy(turns = 0, tokens = 0) }, emptyList())) { models++ } }
        screen.assertTextShown(page, "Son iki haftada hiç kullanım birimi harcamadım.")
        screen.assertTextGone(page, "Hangi modele gitti")
        screen.click(page, "Model sayfasını aç")
        assertEquals(1, models)
    }

    @Test fun `the store's last 7 days end today, oldest first, and only count their own day`() {
        val store = UsageStore(File(Files.createTempDirectory("usage-page").toFile(), "usage.json"))
        val today = LocalDate.now()
        val millis = { day: LocalDate -> day.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli() + 3_600_000 }
        store.add(UsageStore.Entry(millis(today), "dsh", "m", null, 500))
        store.add(UsageStore.Entry(millis(today.minusDays(1)), "dsh", "m", null, 300))
        store.add(UsageStore.Entry(millis(today.minusDays(8)), "dsh", "m", null, 999))
        val week = store.lastDays(7)
        assertEquals(7, week.size)
        assertEquals(today.minusDays(6), week.first().first)
        assertEquals(today, week.last().first)
        assertEquals(1 to 500L, week.last().second)
        assertEquals(1 to 300L, week[5].second)
        assertEquals(0 to 0L, week.first().second)
    }
}
