package dev.clavent.ui.home

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import dev.clavent.checklist.Checklist
import dev.clavent.futures.Kind
import dev.clavent.futures.Position
import dev.clavent.goals.Goal
import dev.clavent.goals.GoalState
import dev.clavent.goals.Meter
import dev.clavent.goals.MeterKind
import dev.clavent.goals.Plan
import dev.clavent.goals.Question
import dev.clavent.goals.QuestionOption
import dev.clavent.goals.Reading
import dev.clavent.goals.Verdict
import dev.clavent.sports.Game
import dev.clavent.sports.GameState
import dev.clavent.sports.Side
import dev.clavent.sports.Sport
import dev.clavent.ui.ScreenshotTestApplication
import dev.clavent.ui.chat.BackgroundCard
import dev.clavent.ui.chat.DayFacts
import dev.clavent.ui.mind.MindSaying
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

/** One fact per area, from its records, and the one thing the page asks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = ScreenshotTestApplication::class, qualifiers = "tr")
class HomeFactsTest {
    private val res get() = ApplicationProvider.getApplicationContext<Application>().resources

    private fun facts(hidden: Boolean = false) = HomeFacts(res, hidden, ZoneOffset.UTC) { "%02d:%02d".format(it.hour, it.minute) }

    @Test fun `the budget says what is left today, or the main balance, and nothing while amounts are hidden`() {
        assertEquals("Bugün 840\u00A0TL kaldı", facts().budget(DayFacts(budgetLeft = "840", mainMoney = "9.000")))
        assertEquals("Günlük sınırı 60\u00A0TL aştın", facts().budget(DayFacts(budgetLeft = "−60")))
        assertEquals("Ana paran 9.000\u00A0TL", facts().budget(DayFacts(mainMoney = "9.000")))
        assertNull(facts().budget(DayFacts()))
        assertNull(facts(hidden = true).budget(DayFacts(budgetLeft = "840")))
    }

    private fun position(
        pnl: Double?,
        kind: Kind = Kind.REAL,
    ) = Position("p", kind, null, "BTCUSDT", dev.clavent.futures.Side.LONG, 100.0, 1.0, 90.0, 120.0, 0, 0, unrealizedPnl = pnl)

    @Test fun `futures speaks of real money only, and says nothing without an account`() {
        assertNull(facts().futures(null))
        assertEquals("Açık gerçek işlem yok", facts().futures(listOf(position(5.0, Kind.PAPER))))
        assertEquals("▲ +12,40 USDT", facts().futures(listOf(position(12.4))))
        assertEquals("hidden: how many, not how much", "1 açık pozisyon", facts(hidden = true).futures(listOf(position(12.4))))
        assertEquals("1 açık pozisyon", facts().futures(listOf(position(null))))
    }

    @Test fun `health counts glasses, then steps, then the last pressure`() {
        val all = AreaReads(DayFacts(pressure = "120/80"), waterMl = 750.0, steps = 4_120.0)
        assertEquals("3 bardak su", facts().health(all))
        assertEquals("4.120 adım", facts().health(all.copy(waterMl = 100.0)))
        assertEquals("Tansiyon 120/80", facts().health(all.copy(waterMl = null, steps = null)))
        assertNull(facts().health(AreaReads()))
    }

    private fun game(
        state: GameState,
        hour: Int,
        home: String = "gs",
        score: Int? = null,
    ) = Game(
        "$home$hour",
        "tur.1",
        Sport.FOOTBALL,
        LocalDate.of(2026, 12, 23).atTime(hour, 0).toInstant(ZoneOffset.UTC).toEpochMilli(),
        state,
        if (score == null) "" else "67'",
        Side(home, "Galatasaray", "GS", score),
        Side("fb", "Fenerbahçe", "FB", score),
    )

    @Test fun `sports tells the running score, else when a followed team plays`() {
        val later = game(GameState.PRE, 20)
        val reads = AreaReads(games = listOf(later), sportOn = { true }, followed = setOf("gs"))
        assertEquals("Galatasaray 20:00'de oynuyor", facts().sports(reads))
        assertEquals("the followed side is named", "Fenerbahçe 20:00'de oynuyor", facts().sports(reads.copy(followed = setOf("fb"))))
        assertEquals("GS 1–1 FB 67'", facts().sports(reads.copy(games = listOf(later, game(GameState.LIVE, 9, score = 1)))))
        assertNull("nobody followed plays", facts().sports(reads.copy(followed = setOf("bjk"))))
        assertNull("the sport is switched off", facts().sports(reads.copy(sportOn = { false })))
        assertNull(facts().sports(reads.copy(games = listOf(game(GameState.POST, 9, score = 2)))))
    }

    private val question = Question("q1", "Bilet için hangi tarihe bakayım?", "Fiyatlar farklı.", listOf(QuestionOption(1, "15 Haziran")), "Sürdürürüm.", 1)
    private val holiday = Goal("tatil", "Tatil", "Tatile çıkmak istiyorum", Meter(MeterKind.SAVING, "7"), GoalState.ACTIVE, Plan(1, emptyList()), 1, question = question)

    @Test fun `a goal is told with its number, a goal without a reading is not`() {
        val today = LocalDate.of(2026, 12, 23)
        val read = mapOf("tatil" to Reading(Verdict.ON_TRACK, value = 1_700_000.0, target = 6_000_000.0))
        assertTrue(facts().goals(listOf(holiday), read, today).orEmpty().startsWith("Tatil, 17.000"))
        assertNull(facts().goals(listOf(holiday), emptyMap(), today))
        assertNull(facts().goals(listOf(holiday.copy(state = GoalState.DONE)), read, today))
        assertTrue("17.000" !in facts(hidden = true).goals(listOf(holiday), read, today).orEmpty())
    }

    @Test fun `tasks, lists, memory and notices each say one thing or nothing`() {
        val f = facts()
        assertEquals("Şu an: Kargo", f.tasks(DayWork(running = "Kargo", next = LocalTime.NOON to "Su"), 4))
        assertEquals("12:00: Su", f.tasks(DayWork(next = LocalTime.NOON to "Su"), 4))
        assertEquals("4 görev", f.tasks(DayWork(), 4))
        assertNull(f.tasks(DayWork(), 0))

        fun list(
            title: String,
            content: String,
        ) = Checklist(title, title, content, emptyList(), 1)
        assertEquals("Market, 2 açık madde", f.lists(listOf(list("Bitti", "- [x] a"), list("Market", "- [ ] süt\n- [x] su\n- [ ] ekmek"))))
        assertNull(f.lists(listOf(list("Bitti", "- [x] a"))))
        assertEquals("2 yeni", f.unseen(2))
        assertNull(f.unseen(0))
        assertNull(f.memory(0))
    }

    private val habit = TodayHabitCard("h1", "habit:x", "x", "Her sabah postana bakıyorsun", "Bunu 08:00'de ben yapayım mı?", "{}")
    private val all =
        AskSources(
            waiting = listOf(BackgroundCard("r1", 5, "Kargo nerede?", "Giriş istedi", true), BackgroundCard("r2", 9, "Fatura", "Okuyamadım", true)),
            goals = listOf(holiday),
            habit = habit,
            overlap = "10:30",
            day = "2026-12-23",
            suggestions = listOf(AskedSuggestion("s1", "Faturan geldi", "Hatırlat")),
            hint = MindSaying("f1", "Hafta sonu harcaman arttı", "Son dört hafta", "Aç", "", false),
        )

    @Test fun `every source is asked in its turn, the newest waiting job first`() {
        assertEquals(listOf("wait:r2", "wait:r1", "goal:q1", "habit:h1", "overlap:2026-12-23:10:30", "sugg:s1", "hint:f1"), homeAsks(res, all, emptySet()).map { it.id })
        val goal = homeAsks(res, all, emptySet()).first { it.kind == AskKind.GOAL }
        assertEquals("Bilet için hangi tarihe bakayım?", goal.title)
        assertEquals("the goal it belongs to", "Tatil", goal.note)
        assertEquals("only a habit can be refused for good", listOf(AskKind.HABIT), homeAsks(res, all, emptySet()).filter { it.never != null }.map { it.kind })
    }

    @Test fun `what was put off stays away and the next one comes up`() {
        assertEquals("goal:q1", firstAsk(homeAsks(res, all, setOf("wait:r1", "wait:r2")))?.id)
        assertTrue("a goal that ended asks nothing", homeAsks(res, AskSources(goals = listOf(holiday.copy(state = GoalState.DROPPED))), emptySet()).isEmpty())
    }

    @Test fun `the put-off list keeps the newest fifty`() {
        val prefs = ApplicationProvider.getApplicationContext<Application>().getSharedPreferences("t", 0)
        val passes = PassedAsks(prefs)
        assertTrue(passes.all().isEmpty())
        (1..60).forEach { passes.add("a$it") }
        passes.add("a30")
        val kept = PassedAsks(prefs).all()
        assertEquals(50, kept.size)
        assertEquals("a30", kept.last())
        assertTrue("a10" !in kept && "a12" in kept)
    }
}
