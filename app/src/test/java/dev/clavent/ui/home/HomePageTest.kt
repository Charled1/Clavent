package dev.clavent.ui.home

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.chat.ThreadPhase
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.page
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalTime

/** The home page of maketler-8 with a made-up day. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w392dp-h1100dp")
class HomePageTest {
    private val screen = ComposeRenderHarness()

    @After
    fun tearDown() = screen.dispose()

    private val names =
        listOf("Bütçe" to "Bugün 840 TL kaldı", "Vadeli" to "Açık gerçek işlem yok", "Sağlık" to "3 bardak su", "Spor" to "Galatasaray 20:00'de oynuyor", "Hedefler" to "Tatil, 17.000 ₺ / 60.000 ₺", "Görevler" to "10:00: Kargo nerede?", "Listeler" to "Market, 2 açık madde", "Hafıza" to "48 kayıt", "Yatırım" to null)
    private val keys = listOf("budget", "futures", "health", "sports", "goals", "tasks", "lists", "memory", "invest")
    private val ask = HomeAsk("sugg:1", AskKind.GOAL, "Bilet için hangi tarihe bakayım?", "Tatil", "Bak ve yanıtla", "Şimdi değil")
    private val day =
        HomeUi(
            LocalTime.of(9, 14),
            "Günaydın, Deniz",
            DayState.FreeUntil(LocalTime.of(10, 0), "Ekip toplantısı"),
            listOf(DayMark(10f, 11f, "Ekip toplantısı"), DayMark(16.5f, 17.25f, "Diş hekimi")),
            DayWork(
                3,
                0,
                null,
                LocalTime.of(10, 0) to "Kargo nerede?",
                listOf(7.5f, 8f, 9f).map {
                    WorkMark(it, ThreadPhase.DONE, "Kargo nerede?")
                } + listOf(10f, 11f, 13.5f, 16f, 18.5f, 21.25f).map { WorkMark(it, ThreadPhase.PLANNED, "Su") },
            ),
            listOf(ask),
            TodayDigestCard("Sabah özeti", "Takvim\n10:00 Ekip toplantısı", "2026-12-23/MORNING", "07:30 · yerel"),
            keys.zip(names) { k, (n, f) -> HomeArea(k, n, f) },
        )

    private fun shot(
        name: String,
        ui: HomeUi = day,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        tall: Int = 844,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) { Box(Modifier.width(392.dp).height(tall.dp).page()) { HomePageView(ui, HomePageActions(seeCalendar = {})) } }
    }

    @Test fun homeDark() = shot("home-dark")

    @Test fun homeLight() = shot("home-light", theme = AppSettings.Theme.LIGHT)

    @Test
    @Config(fontScale = 1.5f)
    fun homeLargeText() = shot("home-large-text", tall = 1100)

    @Test fun homeStuck() =
        shot(
            "home-stuck-dark",
            day.copy(
                now = LocalTime.of(17, 40),
                state = DayState.Reminder(LocalTime.of(18, 30), "Annemi ara"),
                mine = day.mine + DayMark(18.5f, null, "Annemi ara"),
                work =
                    DayWork(
                        2,
                        1,
                        "Akşam özeti",
                        null,
                        listOf(WorkMark(7.5f, ThreadPhase.DONE, "a"), WorkMark(9f, ThreadPhase.DONE, "a"), WorkMark(12f, ThreadPhase.ATTENTION, "a"), WorkMark(17.6f, ThreadPhase.RUNNING, "a")),
                    ),
                asks =
                    listOf(
                        HomeAsk("wait:1", AskKind.WAITING, "Kargo nerede?", "Takip sayfası giriş istedi, şifreni bilmiyorum.", "Bak", "Şimdi değil"),
                        HomeAsk("habit:1", AskKind.HABIT, "x", null, "Kur"),
                    ),
            ),
        )

    @Test fun `a closed calendar is opened from the page itself`() {
        val asked = mutableListOf<String>()
        val closed = day.copy(state = DayState.Unknown)
        screen.click(screen.render { HomePageView(closed, HomePageActions(seeCalendar = { asked += "calendar" })) }, "Takvim izni ver")
        assertEquals(listOf("calendar"), asked)
    }

    /** A first day: no calendar access, nothing done, nothing known. */
    @Test fun homeFirstDay() = shot("home-first-day", HomeUi(LocalTime.of(9, 14), "Günaydın", DayState.Unknown, areas = day.areas.map { it.copy(fact = null) }), tall = 560)

    @Test fun `every tap goes where its words say`() {
        val done = mutableListOf<String>()
        val act =
            HomePageActions(
                calendar = { done += "calendar" },
                jobs = { done += "jobs" },
                area = { done += it },
                edit = { done += "edit" },
                map = { done += "map" },
                yes = { done += "yes " + it.id },
                no = { done += "no " + it.id },
            )
        val page = screen.render { HomePageView(day, act) }
        screen.assertTextShown(page, "10:00'a kadar boşsun, sonra Ekip toplantısı var.")
        screen.assertTextShown(page, "Bugün 3 işi bitirdim. Sana bir sorum var.")
        screen.click(page, "Senin günün: 10:00 Ekip toplantısı, 16:30 Diş hekimi. Takvimi aç")
        screen.click(
            page,
            "Benim işlerim: " + listOf("07:30 Kargo nerede?, Tamam", "08:00 Kargo nerede?, Tamam", "09:00 Kargo nerede?, Tamam", "10:00 Su, Planlı", "11:00 Su, Planlı", "13:30 Su, Planlı", "16:00 Su, Planlı", "18:30 Su, Planlı", "21:15 Su, Planlı").joinToString() + ". Görevleri aç",
        )
        for (word in listOf("Bak ve yanıtla", "Şimdi değil", "Sağlık")) screen.click(page, word)
        screen.assertTextGone(page, "Hafıza")
        for (word in listOf("Bütün alanlar", "Hafıza", "Düzenle", "Atlas")) screen.click(page, word)
        assertEquals(listOf("calendar", "jobs", "yes sugg:1", "no sugg:1", "health", "memory", "edit", "map"), done)
    }

    @Test fun `the written summary opens where it stands`() {
        val body = "Takvim\n10:00 Ekip toplantısı"
        val page = screen.render { HomePageView(day, HomePageActions()) }
        screen.assertTextGone(page, body)
        screen.click(page, "Sabah özeti hazır, oku")
        screen.assertTextShown(page, body)
        screen.click(page, "Sabah özeti, kapat")
        screen.assertTextGone(page, body)
    }
}
