package dev.clavent.goals

import dev.clavent.signal.DayValue
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.time.LocalDate

/** The areas' records as the test wants them. */
internal class FakeSources : GoalSources {
    var saving: SavingNow? = null
    var category: CategoryNow? = null
    var days: DayRecords? = null
    var left: Int? = null
    var planned: List<LocalDate>? = null

    override suspend fun saving(id: Long) = saving

    override suspend fun category(name: String) = category

    override suspend fun days(
        metric: String,
        from: LocalDate,
    ) = days?.let { d -> d.copy(totals = d.totals.filterKeys { it >= from }) }

    override suspend fun left(what: String) = left

    override suspend fun planned(words: String) = planned

    override suspend fun matches(team: String) = planned
}

internal val TODAY: LocalDate = LocalDate.of(2026, 12, 23)

internal fun goal(
    kind: MeterKind,
    source: String = "",
    perWeek: Int? = null,
    due: LocalDate? = null,
    start: LocalDate = TODAY.minusDays(35),
    steps: List<Step> = emptyList(),
    id: String = "g1",
) = Goal(
    id,
    "Tatil",
    "Tatil için para biriktirmek istiyorum",
    Meter(kind, source, perWeek),
    GoalState.ACTIVE,
    Plan(1, steps, approvedOn = start),
    createdAt = 1,
    due = due,
    startedOn = start,
)

class MetersTest {
    @get:Rule val folder = TemporaryFolder()

    private val sources = FakeSources()
    private val meters = Meters(sources)

    private fun read(g: Goal) = runBlocking { meters.read(g, TODAY) }

    private fun line(
        days: Int,
        perDay: Double,
        now: Double,
    ) = (days downTo 1).map { DayValue(TODAY.minusDays(it.toLong()), now - it * perDay) }

    private fun nights(marks: String) =
        marks.withIndex().filter { it.value != '-' }.associate { (i, c) -> TODAY.minusDays((marks.length - i).toLong()) to if (c == '1') 440.0 else 300.0 }

    @Test
    fun `a saving that keeps its pace is on track, one that cannot make it is behind`() {
        val g = goal(MeterKind.SAVING, "7", due = TODAY.plusDays(100))
        sources.saving = SavingNow(1_000_000, 1_900_000, null, line(60, 10_000.0, 1_000_000.0))
        val good = read(g)
        assertEquals(Verdict.ON_TRACK, good.verdict)
        assertEquals(1_000_000.0, good.value!!, 0.0)
        assertEquals(2_000_000.0, good.ahead.last().mid, 1.0)
        sources.saving = sources.saving!!.copy(target = 6_000_000)
        val bad = read(g)
        assertEquals(Verdict.BEHIND, bad.verdict)
        assertEquals(0.0, bad.chance!!, 0.0)
    }

    @Test
    fun `savings that melt away end at nothing, not below it`() {
        sources.saving = SavingNow(300_000, 1_900_000, null, line(60, -20_000.0, 300_000.0))
        val r = read(goal(MeterKind.SAVING, "7", due = TODAY.plusDays(100)))
        assertEquals(0.0, r.ahead.minOf { it.low }, 0.0)
        assertEquals(0.0, r.ahead.last().mid, 0.0)
        assertEquals(Verdict.BEHIND, r.verdict)
    }

    @Test
    fun `with less than two weeks of records nothing is foretold`() {
        sources.saving = SavingNow(1_000_000, 6_000_000, TODAY.plusDays(100), line(12, 10_000.0, 1_000_000.0))
        val r = read(goal(MeterKind.SAVING, "7"))
        assertEquals(Verdict.UNKNOWN, r.verdict)
        assertEquals(Unknown.TOO_EARLY, r.unknown)
        assertTrue(r.ahead.isEmpty())
        assertNull(r.chance)
    }

    @Test
    fun `a day without a record is neither kept nor missed`() {
        sources.days = DayRecords(420.0, nights("1010100"), adds = false)
        val kept = goal(MeterKind.DAYS_PER_WEEK, "sleep", 3, start = TODAY.minusDays(7))
        assertEquals(Verdict.ON_TRACK, read(kept).verdict)
        // Two kept, two without a record: three of seven is still possible, so nobody may call it failed.
        sources.days = DayRecords(420.0, nights("10-10-0"), adds = false)
        val open = read(kept)
        assertEquals(Verdict.UNKNOWN, open.verdict)
        assertEquals(Unknown.NO_RECORD, open.unknown)
        assertEquals(listOf(true, false, null, true, false, null, false), open.days.map { it.met })
        assertEquals(2.0, open.value!!, 0.0)
        // The same week fully written down is a miss.
        sources.days = DayRecords(420.0, nights("1001000"), adds = false)
        assertEquals(Verdict.BEHIND, read(kept).verdict)
        // And no record at all is not a miss.
        sources.days = DayRecords(420.0, emptyMap(), adds = false)
        assertEquals(Verdict.UNKNOWN, read(kept).verdict)
    }

    @Test
    fun `today counts only once it is met`() {
        val g = goal(MeterKind.DAYS_PER_WEEK, "steps", 7, start = TODAY.minusDays(7))
        val week = (1L..7L).associate { TODAY.minusDays(it) to 9_000.0 }
        sources.days = DayRecords(8_000.0, week + (TODAY to 900.0), adds = true)
        val early = read(g)
        assertEquals(Verdict.ON_TRACK, early.verdict)
        assertEquals(TODAY.minusDays(1), early.days.last().day)
        sources.days = DayRecords(8_000.0, week + (TODAY to 8_100.0), adds = true)
        assertEquals(TODAY, read(g).days.last().day)
    }

    @Test
    fun `without the area's own daily goal there is nothing to measure against`() {
        sources.days = DayRecords(null, nights("1111111"), adds = false)
        assertEquals(Unknown.NO_SOURCE, read(goal(MeterKind.DAYS_PER_WEEK, "sleep", 5)).unknown)
    }

    @Test
    fun `a category under its limit is on track until the replayed days break it`() {
        val start = TODAY.minusDays(22)
        val days = (0L..22L).map { DayValue(start.plusDays(it), 10_000.0) }
        sources.category = CategoryNow(230_000, 370_000, start, start.plusDays(31), days)
        val g = goal(MeterKind.CATEGORY_LIMIT, "Yemek")
        val r = read(g)
        assertEquals(Verdict.ON_TRACK, r.verdict)
        assertEquals(230_000.0, r.past.last().value, 0.0)
        assertEquals(310_000.0, r.ahead.last().mid, 1.0)
        sources.category = sources.category!!.copy(limit = 300_000)
        assertEquals(Verdict.BEHIND, read(g).verdict)
        sources.category = sources.category!!.copy(limit = 200_000)
        assertEquals(Verdict.BEHIND, read(g).verdict)
    }

    @Test
    fun `steps count only what is finished, and a repeating one never finishes`() {
        val steps =
            listOf(
                Step(1, "Rapor", Who.USER, TODAY.minusDays(3), doneOn = TODAY.minusDays(4), byWord = true),
                Step(2, "Randevu", Who.AGENT, TODAY.plusDays(4)),
                Step(3, "Fiyata bak", Who.AGENT, TODAY.minusDays(9), every = 7, doneOn = TODAY.minusDays(2)),
            )
        val g = goal(MeterKind.STEPS_DONE, steps = steps, due = TODAY.plusDays(60))
        val r = read(g)
        assertEquals(1.0, r.value!!, 0.0)
        assertEquals(2.0, r.target!!, 0.0)
        assertEquals(Verdict.ON_TRACK, r.verdict)
        val late = g.copy(plan = g.plan.copy(steps = steps.map { if (it.id == 2) it.copy(day = TODAY.minusDays(1)) else it }))
        assertEquals(Verdict.BEHIND, read(late).verdict)
    }

    @Test
    fun `a calendar entry or a match proves a plan, never the deed`() {
        sources.planned = listOf(TODAY.plusDays(2))
        for (kind in listOf(MeterKind.CALENDAR, MeterKind.SPORTS)) {
            val r = read(goal(kind, "x"))
            assertEquals(Verdict.UNKNOWN, r.verdict)
            assertEquals(Unknown.PLAN_ONLY, r.unknown)
        }
    }

    @Test
    fun `what is left on the phone counts down to zero`() {
        val counts = (20 downTo 1).map { DayValue(TODAY.minusDays(it.toLong()), 1_000.0 + it * 50) }
        sources.left = 1_000
        val g = goal(MeterKind.PHONE_LEFT, "photos", due = TODAY.plusDays(30)).copy(counted = counts)
        assertEquals(Verdict.ON_TRACK, read(g).verdict)
        assertTrue(read(g).ahead.all { it.low >= 0 })
        assertEquals(Verdict.BEHIND, read(g.copy(due = TODAY.plusDays(5))).verdict)
        sources.left = 0
        assertEquals(Verdict.DONE, read(g).verdict)
    }

    @Test
    fun `the user's word finishes a yes or no goal`() {
        val g = goal(MeterKind.USER_WORD)
        assertEquals(Verdict.UNKNOWN, read(g).verdict)
        assertEquals(Verdict.DONE, read(g.copy(said = listOf(WordDay(TODAY, true)))).verdict)
        assertEquals(Verdict.UNKNOWN, read(g.copy(said = listOf(WordDay(TODAY, false)))).verdict)
    }

    @Test
    fun `the record survives a restart, and an unreadable one is set aside`() {
        val store = GoalStore(folder.root)
        store.update { it.copy(goals = listOf(goal(MeterKind.SAVING, "7"))) }
        assertEquals("7", GoalStore(folder.root).open().goals.single().meter.source)
        File(folder.root, "goals.sealed").writeText("{broken")
        assertTrue(GoalStore(folder.root).open().goals.isEmpty())
        assertNotNull(File(folder.root, "goals.sealed.bak").takeIf { it.isFile })
    }

    @Test
    fun `a backup carries the plan without numbers, and a restored goal waits`() {
        val store = GoalStore(folder.newFolder("a"))
        val full = goal(MeterKind.PHONE_LEFT, "photos").copy(counted = listOf(DayValue(TODAY, 9.0)), said = listOf(WordDay(TODAY, true)), log = listOf(LogLine(1, "x")))
        store.update { it.copy(goals = listOf(full)) }
        val to = folder.newFolder("b")
        store.export(File(to, GoalStore.EXPORT))
        val back = GoalStore(to).open().goals.single()
        assertEquals(full.copy(state = GoalState.PAUSED, counted = emptyList(), said = emptyList(), log = emptyList()), back)
        assertTrue(!File(to, GoalStore.EXPORT).exists())
        assertEquals(back, GoalStore(to).open().goals.single())
    }

    @Test
    fun `the chance of enough good days`() {
        assertEquals(1.0, Meters.atLeast(0, 7, 0.3), 1e-9)
        assertEquals(0.5, Meters.atLeast(1, 1, 0.5), 1e-9)
        assertEquals(0.028_795_5, Meters.atLeast(5, 7, 0.3), 1e-6)
    }
}
