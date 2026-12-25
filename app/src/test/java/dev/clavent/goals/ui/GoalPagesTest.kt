package dev.clavent.goals.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.goals.Goal
import dev.clavent.goals.GoalHint
import dev.clavent.goals.GoalLife
import dev.clavent.goals.GoalState
import dev.clavent.goals.LogLine
import dev.clavent.goals.LogTone
import dev.clavent.goals.Meter
import dev.clavent.goals.MeterKind
import dev.clavent.goals.Plan
import dev.clavent.goals.Reading
import dev.clavent.goals.Step
import dev.clavent.goals.Unknown
import dev.clavent.goals.Verdict
import dev.clavent.goals.Who
import dev.clavent.health.HealthMetric
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.page
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** The goal pages (ADR-0106) over invented records, measured by the same meters the app uses. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w392dp-h2600dp", sdk = [35], application = ScreenshotTestApplication::class)
class GoalPagesTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var life: GoalLife
    private val today get() = life.today

    @Before
    fun setUp() {
        Locale.setDefault(Locale("tr", "TR"))
        life = GoalLife(folder.root)
        life.prefs.accept(HealthMetric.SLEEP, 420.0)
        ("1010100" + "0100-10" + "01-0010" + "-000100" + "010-010").forEachIndexed { i, c ->
            life.day(
                HealthMetric.SLEEP,
                35L - i,
                when (c) {
                    '1' -> 440.0
                    '0' -> 330.0
                    else -> null
                },
            )
        }
    }

    private fun at(
        back: Long,
        hour: Int,
    ) = today.minusDays(back).atTime(hour, 30).atZone(life.zone).toInstant().toEpochMilli()

    private fun day(
        m: Int,
        d: Int,
        y: Int = 2026,
    ) = LocalDate.of(y, m, d)

    internal val holiday
        get() =
            Goal(
                "tatil",
                "Tatil",
                "Haziranda tatile çıkmak için 60.000 lira biriktirmek istiyorum",
                Meter(MeterKind.SAVING, "7"),
                GoalState.ACTIVE,
                Plan(
                    3,
                    listOf(
                        Step(1, "Birikimi maaş gününe bağlamak", Who.AGENT, day(11, 1), doneOn = day(11, 1)),
                        Step(2, "Kullanmadığın bir aboneliği iptal etmek", Who.USER, day(12, 15), doneOn = day(12, 15), byWord = true),
                        Step(3, "Yemek harcamana bakmak", Who.AGENT, day(12, 1), every = 7, doneOn = day(12, 22)),
                        Step(4, "Uçak bileti fiyatına bakmak", Who.AGENT, day(1, 15, 2027)),
                    ),
                    approvedOn = day(12, 1),
                ),
                1,
                startedOn = day(10, 1),
                log =
                    listOf(
                        LogLine(at(8, 9), "Aboneliğin iptal edildiğini hareketlerde gördüm.", LogTone.GOOD),
                        LogLine(at(5, 9), "Bilet sitesi açılmadı, fiyatı okuyamadım.", LogTone.BAD),
                        LogLine(at(4, 9), "Bilet sitesini bu kez açabildim. Haziran için ilk fiyat 6.850 ₺."),
                        LogLine(at(1, 9), "Yemek harcamana baktım, bir şey yapmadım."),
                        LogLine(at(0, 8), "Yemek harcamana baktım. Sınırın içinde, bir şey yapmadım."),
                    ),
            )

    private val sleep get() =
        Goal(
            "uyku",
            "Uyku",
            "Haftada 5 gece 7 saat uyumak istiyorum",
            Meter(MeterKind.DAYS_PER_WEEK, "sleep", 5),
            GoalState.ACTIVE,
            Plan(1, emptyList(), approvedOn = today.minusDays(35)),
            2,
            startedOn = today.minusDays(35),
        )

    private val licence
        get() =
            Goal(
                "ehliyet",
                "Ehliyeti yenilemek",
                "Ehliyetimin süresi 14 Mart'ta doluyor, son güne kalmasın",
                Meter(MeterKind.STEPS_DONE),
                GoalState.ACTIVE,
                Plan(
                    1,
                    listOf(
                        Step(1, "Sağlık raporunu almak", Who.USER, day(1, 5, 2027)),
                        Step(2, "Boş randevulara bakmak", Who.AGENT, day(1, 20, 2027)),
                        Step(3, "Başvuruyu yapmak", Who.USER, day(2, 10, 2027)),
                    ),
                    approvedOn = today.minusDays(3),
                ),
                3,
                due = day(3, 14, 2027),
                startedOn = today.minusDays(3),
            )

    private val food get() =
        Goal(
            "yemek",
            "Dışarıda yemek",
            "Yemeği sınırın altında tut",
            Meter(MeterKind.CATEGORY_LIMIT, "Yemek"),
            GoalState.ACTIVE,
            Plan(1, emptyList()),
            4,
            startedOn = today.minusDays(20),
        )

    private val res get() = ApplicationProvider.getApplicationContext<Application>().resources

    private fun ui(
        goals: List<Goal>,
        hidden: Boolean = false,
        hints: List<GoalHint> = emptyList(),
    ): GoalsUi {
        val readings = runBlocking { goals.filter { it.state.open }.associate { it.id to life.meters.read(it, today) } }
        return GoalsUi(goals, readings, today, GoalWords(res, MoneyLook(hidden), today), hints)
    }

    private fun shot(
        name: String,
        tall: Int,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        wide: Int = 392,
        page: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) { Box(Modifier.width(wide.dp).height(tall.dp).page()) { page() } }
    }

    private val ended get() = listOf(food.copy(id = "a", state = GoalState.DONE, endedOn = today.minusDays(9)), food.copy(id = "b", state = GoalState.DROPPED, endedOn = today.minusDays(30)))

    @Test
    fun overviewDark() = shot("goals-overview-dark", 1000) { GoalsOverview(ui(listOf(holiday, sleep, licence, food) + ended), GoalActions()) }

    @Test
    fun overviewLight() = shot("goals-overview-light", 1000, AppSettings.Theme.LIGHT) { GoalsOverview(ui(listOf(holiday, sleep, licence, food) + ended), GoalActions()) }

    @Test
    @Config(fontScale = 1.3f)
    fun overviewLargeNarrow() = shot("goals-overview-large", 1250, wide = 320) { GoalsOverview(ui(listOf(holiday, sleep, licence, food), hidden = true), GoalActions()) }

    @Test
    fun emptyDark() = shot("goals-empty-dark", 700) { GoalsOverview(ui(emptyList(), hints = listOf(GoalHint.Saving("Bilgisayar"), GoalHint.Photos(6_200))), GoalActions()) }

    @Test
    fun emptyLight() = shot("goals-empty-light", 520, AppSettings.Theme.LIGHT) { GoalsOverview(ui(emptyList()), GoalActions()) }

    @Test
    fun savingDark() = shot("goals-saving-dark", 1300) { GoalPage(holiday, ui(listOf(holiday)), GoalActions()) }

    @Test
    fun savingLight() = shot("goals-saving-light", 1300, AppSettings.Theme.LIGHT) { GoalPage(holiday, ui(listOf(holiday)), GoalActions()) }

    @Test
    fun sleepDark() = shot("goals-sleep-dark", 620) { GoalPage(sleep, ui(listOf(sleep)), GoalActions()) }

    @Test
    fun stepsLight() = shot("goals-steps-light", 720, AppSettings.Theme.LIGHT) { GoalPage(licence, ui(listOf(licence)), GoalActions()) }

    @Test
    fun wordDark() {
        val word = food.copy(meter = Meter(MeterKind.USER_WORD), title = "Kitabı bitirmek", due = day(1, 31, 2027))
        shot("goals-word-dark", 620) { GoalPage(word, ui(listOf(word)), GoalActions()) }
    }

    @Test
    @Config(fontScale = 1.3f)
    fun savingLargeNarrow() = shot("goals-saving-large", 1700, wide = 320) { GoalPage(holiday, ui(listOf(holiday), hidden = true), GoalActions()) }

    @Test
    fun `hidden amounts never reach the page's words`() {
        val u = ui(listOf(holiday), hidden = true)
        val r = u.readings.getValue(holiday.id)
        val said = u.words.headline(holiday, r) + u.words.status(holiday, r) + u.words.sentence(holiday, r).replace("15 Haziran", "")
        assertFalse(said, said.any(Char::isDigit))
    }

    @Test
    fun `a goal that is behind, unknown or stopped is never painted as going well`() {
        val words = GoalWords(res, MoneyLook(false), today)
        for (v in listOf(Verdict.BEHIND, Verdict.UNKNOWN)) {
            for (state in GoalState.entries) assertNotEquals("$v $state", Tone.GOOD, words.tone(food.copy(state = state), Reading(v, Unknown.NO_RECORD)))
        }
        assertNotEquals(Tone.GOOD, words.tone(food.copy(state = GoalState.STOPPED), Reading(Verdict.ON_TRACK)))
        assertNotEquals(Tone.GOOD, words.tone(food, null))
        assertEquals(Tone.GOOD, words.tone(food, Reading(Verdict.ON_TRACK)))
    }

    @Test
    fun `missing records are told, not counted against the user`() {
        val u = ui(listOf(sleep))
        val said = u.words.sentence(sleep, u.readings.getValue(sleep.id))
        assertTrue(said, "Kaydı olan 31 günün 10 tanesi tuttu." in said && "4 günün kaydı yok" in said)
    }
}
