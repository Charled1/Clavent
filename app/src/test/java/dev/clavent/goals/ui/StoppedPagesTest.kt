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
import dev.clavent.goals.Meter
import dev.clavent.goals.MeterKind
import dev.clavent.goals.Plan
import dev.clavent.goals.Smaller
import dev.clavent.goals.Step
import dev.clavent.goals.StopReason
import dev.clavent.goals.Turn
import dev.clavent.goals.TurnState
import dev.clavent.goals.Wake
import dev.clavent.goals.Who
import dev.clavent.health.HealthMetric
import dev.clavent.settings.AppSettings
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
import java.util.Locale

/** A goal the agent gave up on says why, what it tried and leaves the choice to the user (ADR-0106). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w392dp-h2600dp", sdk = [35], application = dev.clavent.ui.ScreenshotTestApplication::class)
class StoppedPagesTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var life: GoalLife
    private val screen = ComposeRenderHarness()
    private val today get() = life.today
    private val res get() = ApplicationProvider.getApplicationContext<android.app.Application>().resources

    @Before
    fun setUp() {
        Locale.setDefault(Locale("tr", "TR"))
        life = GoalLife(folder.root)
        life.prefs.accept(HealthMetric.SLEEP, 420.0)
        for (i in 0L..34L) life.day(HealthMetric.SLEEP, i, if (i % 7 in listOf(1L, 4L)) 440.0 else 330.0)
    }

    @After
    fun tearDown() = screen.dispose()

    private val sleep
        get() =
            Goal(
                "uyku",
                "Uyku",
                "Haftada 5 gece 7 saat uyumak istiyorum",
                Meter(MeterKind.DAYS_PER_WEEK, "sleep", 5),
                GoalState.STOPPED,
                Plan(
                    4,
                    listOf(
                        Step(1, "Akşam 23.00'te hatırlatmak", Who.AGENT, every = 1, doneOn = today.minusDays(2), times = 19),
                        Step(2, "Uyku düzeni için öneri okumak", Who.AGENT, today.minusDays(20), doneOn = today.minusDays(20), look = true, times = 1),
                        Step(3, "Gece alarmını sadeleştirmek", Who.AGENT, today.minusDays(4)),
                    ),
                    approvedOn = today.minusDays(35),
                ),
                2,
                startedOn = today.minusDays(35),
                empty = 3,
                stop = StopReason.EMPTY_TURNS,
            )

    private fun ui(
        goal: Goal,
        numbers: Boolean = false,
    ) = runBlocking {
        val turns = (1L..5L).map { Turn("t$it", goal.id, today.minusDays(it).atTime(9, 0).atZone(life.zone).toInstant().toEpochMilli(), Wake.STEP, TurnState.EMPTY) }
        GoalsUi(listOf(goal), mapOf(goal.id to life.meters.read(goal, today)), today, GoalWords(res, MoneyLook(false), today), turns = turns, numbers = numbers)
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
    fun stoppedDark() = shot("goals-stopped-dark", 1350) { GoalPage(sleep, ui(sleep), GoalActions()) }

    @Test
    fun stoppedLight() = shot("goals-stopped-light", 1350, AppSettings.Theme.LIGHT) { GoalPage(sleep, ui(sleep), GoalActions()) }

    @Test
    @Config(fontScale = 1.3f)
    fun stoppedLargeNarrow() = shot("goals-stopped-large", 2000, wide = 320) { GoalPage(sleep, ui(sleep), GoalActions()) }

    @Test
    fun `the user chooses between a smaller goal, only the record and the end`() {
        val picked = mutableListOf<Any>()
        val act = GoalActions(restart = { _, to, words -> picked += to to words }, watch = { picked += "watch $it" }, drop = { picked += "drop $it" })
        val page = screen.render { GoalPage(sleep, ui(sleep), act) }
        assertTrue(picked.isEmpty())
        val fewer = res.getQuantityString(R.plurals.goals_less_days, 2, 2)
        screen.click(page, fewer)
        screen.click(page, res.getString(R.string.goals_watch))
        screen.click(page, res.getString(R.string.goals_drop))
        assertEquals(listOf<Any>(Smaller.Days(2) to fewer, "watch uyku", "drop uyku"), picked.toList())
    }

    @Test
    fun `the note about health numbers is shown only while they stay on the phone`() {
        val note = res.getString(R.string.goals_stop_health)
        assertTrue(note in screen.allTexts(screen.render { GoalPage(sleep, ui(sleep), GoalActions()) }))
        screen.dispose()
        assertFalse(note in screen.allTexts(screen.render { GoalPage(sleep, ui(sleep, numbers = true), GoalActions()) }))
    }
}
