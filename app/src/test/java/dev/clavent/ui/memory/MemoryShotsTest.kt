package dev.clavent.ui.memory

import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.memory.LearningMemoryAuto
import dev.clavent.memory.Lesson
import dev.clavent.memory.LessonKind
import dev.clavent.memory.MemoryKind
import dev.clavent.memory.MemoryProvenance
import dev.clavent.memory.UserMemory
import dev.clavent.navpaths.NavPath
import dev.clavent.navpaths.NavStep
import dev.clavent.navpaths.StepKind
import dev.clavent.navpaths.Target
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
import java.time.Instant
import java.time.ZoneOffset
import java.util.Locale

/** Hafıza (maketler-8): the writing about the user with one sentence open, the empty page, and large letters. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h1500dp-xhdpi")
class MemoryShotsTest {
    private val now = Instant.parse("2026-12-23T18:40:00Z").toEpochMilli()
    private val learned = Instant.parse("2026-12-13T18:40:00Z").toEpochMilli()
    private val clock = MemoryClock(now, ZoneOffset.UTC, Locale.forLanguageTag("tr"))

    private fun memory(
        text: String,
        kind: MemoryKind = MemoryKind.FACT,
        at: Long = learned,
        previous: String = "",
    ) = UserMemory(text, kind, text, at, at, MemoryProvenance.MODEL, previous = previous)

    private val known =
        listOf(
            memory("Hafta içi 06:50'de kalkıyor"),
            memory("Maaşı ayın 15'inde yatıyor", previous = "Maaşı ayın 1'inde yatıyor."),
            memory("Kirayı ayın 5'inde ödüyor"),
            memory("Kardeşi Elif Ankara'da yaşıyor"),
            memory("Salı akşamları spora gidiyor", at = now - LearningMemoryAuto.STALE_AFTER_MS - 1),
            memory("Cevapları kısa ve Türkçe seviyor", MemoryKind.PREFERENCE),
            memory("Kahvaltıda kahve değil çay içiyor", MemoryKind.PREFERENCE),
        )
    private val route =
        NavPath(1, "com.ornek.posta", "faturayı bul", listOf(NavStep(StepKind.TAP, "com.ornek.posta", Target(null, "Button", "Ara"))), learned, learned, 3)
    private val lesson = Lesson("1", LessonKind.PLACE, "web_fetch", "magaza.ornek", "", "browser_open", emptyList(), "", 3, learned)
    private val full =
        MemoryUi(
            known,
            listOf(route),
            listOf(lesson),
            true,
            LearnWays(learns = true, silently = true, uses = true),
            SeenWays(on = true, keepDays = 30, excluded = 2, digest = true),
            clock,
        )

    private fun shoot(
        name: String,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/memory-$name.png")) {
        ClaventTheme(theme) { Surface(Modifier.page(), color = pageGround, contentColor = Cp.colors.labelPrimary) { content() } }
    }

    @Test fun known() {
        listOf("dark" to AppSettings.Theme.DARK, "light" to AppSettings.Theme.LIGHT).forEach { (name, theme) ->
            shoot(name, theme) { MemoryPageView(full, MemoryActs(), open = known[1].id) }
        }
    }

    @Config(fontScale = 1.5f, qualifiers = "tr-w390dp-h2400dp-xhdpi")
    @Test
    fun large() = shoot("large") { MemoryPageView(full, MemoryActs(), open = known[4].id) }

    @Config(qualifiers = "tr-w390dp-h844dp-xhdpi")
    @Test
    fun empty() =
        shoot("empty") {
            MemoryPageView(
                MemoryUi(emptyList(), emptyList(), emptyList(), true, LearnWays(learns = false, silently = false, uses = true), SeenWays(on = false), clock),
                MemoryActs(),
            )
        }
}
