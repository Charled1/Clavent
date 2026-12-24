package dev.clavent.goals.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.goals.Goal
import dev.clavent.goals.GoalLife
import dev.clavent.goals.GoalState
import dev.clavent.goals.LogLine
import dev.clavent.goals.LogTone
import dev.clavent.goals.Meter
import dev.clavent.goals.MeterKind
import dev.clavent.goals.Plan
import dev.clavent.goals.Question
import dev.clavent.goals.QuestionOption
import dev.clavent.goals.Step
import dev.clavent.goals.Turn
import dev.clavent.goals.TurnLimits
import dev.clavent.goals.TurnState
import dev.clavent.goals.Wake
import dev.clavent.goals.Who
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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

/** The waiting question, a day that could not be worked and the month's turns (ADR-0106). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w392dp-h2600dp", sdk = [35], application = dev.clavent.ui.ScreenshotTestApplication::class)
class GoalAskPagesTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var life: GoalLife
    private val screen = ComposeRenderHarness()
    private val today get() = life.today
    private val res get() = ApplicationProvider.getApplicationContext<android.app.Application>().resources

    @Before
    fun setUp() {
        Locale.setDefault(Locale("tr", "TR"))
        life = GoalLife(folder.root)
    }

    @After
    fun tearDown() = screen.dispose()

    private fun at(
        back: Long,
        hour: Int,
    ) = today.minusDays(back).atTime(hour, 30).atZone(life.zone).toInstant().toEpochMilli()

    private val question
        get() =
            Question(
                "q1",
                "Bilet için hangi tarihe bakayım?",
                "Fiyat haziranın başında ve sonunda çok farklı.",
                listOf(
                    QuestionOption(1, "15 Haziran haftası", "İlk fiyat 6.850 ₺"),
                    QuestionOption(2, "Fark etmez, en ucuzu", "Haziranın tamamına bakarım"),
                    QuestionOption(3, "Takvime izin günü yaz", request = "Takvimime 15 Haziran için izin günü yaz"),
                ),
                "Haziranın tamamına bakmayı sürdürürüm.",
                at(1, 9),
                notifiedAt = at(1, 9),
            )

    private val holiday
        get() =
            Goal(
                "tatil",
                "Tatil",
                "Haziranda tatile çıkmak istiyorum",
                Meter(MeterKind.SAVING, "7"),
                GoalState.ACTIVE,
                Plan(1, listOf(Step(1, "Uçak bileti fiyatına bakmak", Who.AGENT, LocalDate.of(2027, 1, 15), look = true)), approvedOn = today.minusDays(30)),
                1,
                startedOn = today.minusDays(60),
                question = question,
                log = listOf(LogLine(at(0, 8), "Yapamadım: model yanıt vermedi.", LogTone.BAD)),
            )

    private val turns
        get() =
            listOf(3L, 1L, 0L).map { Turn("t$it", "tatil", at(it, 8), Wake.STEP, TurnState.USEFUL, seconds = 70, tokens = 12_400) }

    private fun ui(
        halt: String? = null,
        works: Boolean = true,
        limits: TurnLimits = TurnLimits(),
    ) = runBlocking {
        GoalsUi(listOf(holiday), mapOf(holiday.id to life.meters.read(holiday, today)), today, GoalWords(res, MoneyLook(false), today), halt = halt, turns = turns, limits = limits, works = works)
    }

    private fun shot(
        name: String,
        tall: Int,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        wide: Int = 392,
        page: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) { Box(Modifier.width(wide.dp).height(tall.dp).background(Cp.colors.bgBase)) { page() } }
    }

    @Test
    fun questionDark() = shot("goals-question-dark", 760) { QuestionPage(holiday, question, ui(), {}) { _, _ -> } }

    @Test
    @Config(fontScale = 1.3f)
    fun questionLargeNarrow() = shot("goals-question-large", 1000, AppSettings.Theme.LIGHT, 320) { QuestionPage(holiday, question, ui(), {}) { _, _ -> } }

    @Test
    fun askedDark() = shot("goals-asked-dark", 820) { GoalsOverview(ui(), GoalActions()) }

    @Test
    fun haltedLight() = shot("goals-halted-light", 900, AppSettings.Theme.LIGHT) { GoalsOverview(ui(halt = "Bugünkü kullanım sınırı doldu."), GoalActions()) }

    @Test
    fun workedDark() = shot("goals-worked-dark", 1200) { GoalPage(holiday, ui(), GoalActions()) }

    @Test
    fun `one tap answers with exactly that option`() {
        val got = mutableListOf<Pair<QuestionOption?, String>>()
        val page = screen.render { QuestionPage(holiday, question, ui(), {}) { o, t -> got += o to t } }
        assertTrue(got.isEmpty())
        screen.click(page, "Takvime izin günü yaz")
        assertEquals(listOf(question.options[2] to "Takvime izin günü yaz"), got.toList())
    }

    @Test
    fun `a day without a model is said on the page, and so is what it needs`() {
        val texts = screen.allTexts(screen.render { GoalsOverview(ui(halt = "Bugünkü kullanım sınırı doldu."), GoalActions()) })
        assertTrue(texts.toString(), texts.any { "Bugünkü kullanım sınırı doldu." in it })
        assertTrue(texts.toString(), question.text in texts)
        assertTrue(texts.toString(), res.getString(R.string.goals_today) in texts)
    }
}
