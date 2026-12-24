package dev.clavent.goals.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.R
import dev.clavent.budget.ui.MoneyLook
import dev.clavent.futures.FuturesSettingsTest
import dev.clavent.goals.FreeKind
import dev.clavent.goals.Goal
import dev.clavent.goals.GoalState
import dev.clavent.goals.Meter
import dev.clavent.goals.MeterKind
import dev.clavent.goals.Plan
import dev.clavent.goals.PlanWish
import dev.clavent.goals.Step
import dev.clavent.goals.Who
import dev.clavent.settings.AppSettings
import dev.clavent.settings.GoalPrefs
import dev.clavent.ui.ComposeRenderHarness
import dev.clavent.ui.chat.AreasDrawer
import dev.clavent.ui.settings.GoalSettingsRows
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import dev.clavent.ui.theme.Space
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** The plan card in the chat, the changed plan on the goal's page and the settings of goals (ADR-0106). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "tr-rTR-w392dp-h2600dp", sdk = [35], application = dev.clavent.ui.ScreenshotTestApplication::class)
class PlanCardTest {
    private val screen = ComposeRenderHarness()

    @After
    fun tearDown() = screen.dispose()

    private val today = LocalDate.of(2026, 12, 23)
    private val res get() = ApplicationProvider.getApplicationContext<android.app.Application>().resources
    private val words get() = GoalWords(res, MoneyLook(false), today)

    @Before
    fun setUp() = Locale.setDefault(Locale("tr", "TR"))

    private fun day(
        m: Int,
        d: Int,
    ) = LocalDate.of(2027, m, d)

    private val holiday =
        Goal(
            "tatil",
            "Tatil",
            "Haziranda tatile çıkmak için 60.000 lira biriktirmek istiyorum",
            Meter(MeterKind.SAVING, "Tatil", wish = 6_000_000.0),
            GoalState.DRAFT,
            Plan(
                1,
                listOf(
                    Step(1, "Birikimi maaş gününe bağlamak", Who.USER, day(1, 1)),
                    Step(2, "Yemek harcamana bakmak", Who.AGENT, day(1, 4), every = 7, look = true),
                    Step(3, "Uçak bileti fiyatına bakmak", Who.AGENT, day(1, 15), look = true),
                ),
                setOf(FreeKind.READ, FreeKind.REMIND),
                asks = "Bilet almadan önce",
            ),
            1,
            due = day(6, 15),
            chat = "s1",
        )

    private fun shot(
        name: String,
        tall: Int,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        wide: Int = 392,
        page: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) { Box(Modifier.width(wide.dp).height(tall.dp).background(Cp.colors.bgBase).padding(Space.page)) { Column { page() } } }
    }

    @Composable
    private fun Card(failed: Boolean = false) = PlanCard(holiday, words, today, failed, {}, {}, {})

    @Test
    fun cardDark() = shot("goals-card-dark", 760) { Card() }

    @Test
    fun cardFailedLight() = shot("goals-card-failed-light", 800, AppSettings.Theme.LIGHT) { Card(failed = true) }

    @Test
    @Config(fontScale = 1.3f)
    fun cardLargeNarrow() = shot("goals-card-large", 1160, wide = 320) { Card() }

    @Test
    fun wishDark() {
        val wish = PlanWish(holiday.plan.copy(version = 2, steps = holiday.plan.steps.drop(1)), "Bilet fiyatları mart ayında düşüyor, o yüzden daha sık bakmak istiyorum.", day(7, 1))
        shot("goals-wish-dark", 760) { WishCard(wish, words, today) {} }
    }

    @Test
    fun settingsDark() = shot("goals-settings-dark", 1300) { GoalSettingsRows(GoalPrefs(FuturesSettingsTest.FakePrefs())) }

    @Test
    @Config(fontScale = 1.3f)
    fun settingsLargeNarrow() = shot("goals-settings-large", 1900, AppSettings.Theme.LIGHT, wide = 320) { GoalSettingsRows(GoalPrefs(FuturesSettingsTest.FakePrefs())) }

    @Test
    fun `each button does its own thing and nothing starts by itself`() {
        val done = mutableListOf<String>()
        val page = screen.render { PlanCard(holiday, words, today, false, { done += "start" }, { done += "change" }, { done += "drop" }) }
        assertTrue(done.isEmpty())
        for (id in listOf(R.string.goals_card_change, R.string.goals_card_drop, R.string.goals_card_start)) screen.click(page, res.getString(id))
        assertEquals(listOf("change", "drop", "start"), done)
    }

    @Test
    fun `the card stands only in the chat it was made in`() {
        val goals = listOf(holiday, holiday.copy(id = "b", state = GoalState.ACTIVE), holiday.copy(id = "c", chat = null))
        assertEquals(listOf(holiday), draftsOf(goals, "s1"))
        assertTrue(draftsOf(goals, "s2").isEmpty())
        assertTrue(draftsOf(goals, null).isEmpty())
    }

    @Test
    fun `the menu row follows its setting at once`() {
        val set = GoalPrefs(FuturesSettingsTest.FakePrefs())
        val page =
            screen.render {
                val on by set.menu.collectAsState()
                AreasDrawer(false, {}, {}, goals = on) {}
            }
        val title = res.getString(R.string.goals_title)
        assertTrue(title in screen.allTexts(page))
        set.setMenu(false)
        screen.assertTextGone(page, title)
    }

    @Test
    fun `a switch on the settings page changes the stored choice`() {
        val set = GoalPrefs(FuturesSettingsTest.FakePrefs())
        val page = screen.render { GoalSettingsRows(set) }
        screen.click(page, res.getString(R.string.goals_set_calendar))
        screen.click(page, res.getString(R.string.goals_set_health))
        assertEquals(FreeKind.entries.toSet() - FreeKind.CALENDAR, set.free.value)
        assertTrue(set.healthNumbers.value)
    }
}
