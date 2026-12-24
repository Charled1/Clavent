package dev.clavent.ui.mind

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.clavent.proactive.CardSource
import dev.clavent.proactive.Kinds
import dev.clavent.proactive.ProactiveCard
import dev.clavent.proactive.Route
import dev.clavent.settings.AppSettings
import dev.clavent.signal.Area
import dev.clavent.signal.MindMemory
import dev.clavent.signal.MindWords
import dev.clavent.signal.Prediction
import dev.clavent.signal.Wording
import dev.clavent.ui.ProactiveCardActions
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.theme.ClaventTheme
import dev.clavent.ui.theme.Cp
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** ADR-0100, maketler-2: the Proaktif page and its reason page, drawn from the real scan of [MindSample]. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr-w390dp-h2000dp")
class MindScreenTest {
    private val now = System.currentTimeMillis()
    private val memory = MindSample.memory()
    private val context: Context get() = RuntimeEnvironment.getApplication()

    private fun look(hidden: Boolean = false) =
        MindLook(MindWords({ Locale.forLanguageTag("tr") }) { id, args -> context.getString(id, *args.toTypedArray()) }, hidden)

    private val cards = ProactiveCardActions(onOpen = {}, onDismiss = {}, onMute = {}, onCallBack = {})
    private val actions = MindActions({}, {}, { _, _ -> }, {}, {}, {}, {}, cards)

    private fun waiting() =
        listOf(
            ProactiveCard("c1", CardSource.RULE, Kinds.MISSED_CALL, "Annenden cevapsız arama", "", null, now - 14 * 60_000L, Route.FEED, action = "tel:1"),
            ProactiveCard("c2", CardSource.RULE, Kinds.UNREAD, "Selin yanıt bekliyor", "", "Yanıtla", now - 3 * 3_600_000L, Route.FEED),
        )

    private fun shoot(
        name: String,
        height: Int,
        theme: AppSettings.Theme = AppSettings.Theme.DARK,
        content: @Composable () -> Unit,
    ) = captureRoboImage(File("src/test/screenshots/$name.png")) {
        ClaventTheme(theme) { Box(Modifier.width(390.dp).height(height.dp).background(Cp.colors.bgBase)) { content() } }
    }

    @Test fun page() = shoot("mind-page", PAGE) { MindContent(MindUi(true, memory, waiting(), 11, false, now), look(), actions) }

    @Test fun pageLight() =
        shoot("mind-page-light", PAGE, AppSettings.Theme.LIGHT) { MindContent(MindUi(true, memory, waiting(), 11, false, now), look(), actions) }

    @Test fun reason() = shoot("mind-reason", REASON) { MindReason(memory.view!!.best!!, memory, look(), { _, _ -> }, {}) }

    @Test fun off() = shoot("mind-off", 420) { MindContent(MindUi(false, MindMemory(), emptyList(), 0, false, now), look(), actions) }

    @Test fun `the sample reaches every part of the page`() {
        val view = memory.view!!
        assertEquals(Area.BUDGET, view.best!!.area)
        assertTrue(view.outlook!!.days.isNotEmpty())
        assertTrue(view.link != null)
        assertTrue(view.ruler.any { it.outside } && view.ruler.any { it.position == null })
    }

    @Test fun `hidden amounts are masked in fixed and model sentences, never in the request`() {
        val best = memory.view!!.best!!
        val shown = look(hidden = true).saying(best, memory)
        assertFalse(shown.title, Regex("""\d+[ \u00A0]₺""").containsMatchIn(shown.title + shown.why))
        assertTrue(Regex("""\d[ \u00A0]₺""").containsMatchIn(shown.request))
        val said = memory.copy(wording = Wording(best.id, "Markete 2.600 ₺ gitti", "Yılda 12 bin değil 1.240,50 TL", "iste"))
        val model = look(hidden = true).saying(best, said)
        assertEquals("Markete •••• ₺ gitti", model.title)
        assertEquals("Yılda 12 bin değil •••• TL", model.why)
        assertTrue(model.byModel)
        assertEquals("Markete 2.600 ₺ gitti", look().saying(best, said).title)
    }

    @Test fun `marks show the last fourteen results and name the area that misses`() {
        fun p(
            i: Int,
            area: String,
            hit: Boolean?,
        ): Prediction {
            val due = LocalDate.of(2026, 11, 1).plusDays(i.toLong())
            return Prediction("$area$i", area, 1.0, 2.0, due, due.minusDays(7), hit?.let { if (it) 1.5 else 9.0 })
        }
        val hits = HitView.of((0 until 12).map { p(it, "budget", true) } + (12 until 18).map { p(it, "health", it % 3 == 0) } + p(40, "budget", null))
        assertEquals(14, hits.marks.size)
        assertEquals(Area.HEALTH, hits.weak)
        assertEquals(LocalDate.of(2026, 12, 11), hits.firstDue)
        assertNull(HitView.of(listOf(p(1, "health", false))).weak)
    }

    @Test fun `old cards and balance news do not wait for the user`() {
        val old = waiting()[0].copy(id = "old", createdAt = now - 49 * 3_600_000L)
        val news = waiting()[1].copy(id = "news", kind = Kinds.MONTH_SAVING)
        assertEquals(listOf("c1", "c2"), dev.clavent.ui.waitingCards(waiting() + old + news, now).map { it.id })
    }

    @Test fun `only the days the change was seen on are marked`() {
        val best = memory.view!!.best!!
        val days = changedDays(best, MindSample.today)
        assertEquals(4, days.size)
        assertTrue(days.all { it.dayOfWeek.value >= 6 })
    }

    private companion object {
        const val PAGE = 1_760
        const val REASON = 1_300
    }
}
