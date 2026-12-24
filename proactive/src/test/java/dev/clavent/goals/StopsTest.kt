package dev.clavent.goals

import dev.clavent.signal.ForecastDay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.DayOfWeek
import java.time.ZoneOffset

/** Stopping, shrinking and the weekly review (ADR-0106, item 4). */
class StopsTest {
    @get:Rule val folder = TemporaryFolder()

    private var now = TODAY.atTime(9, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private val goals by lazy { Goals(GoalStore(folder.root), { now }, { ZoneOffset.UTC }) }
    private var readings = emptyMap<String, Reading>()
    private var act: (Goal) -> Unit = {}
    private val prompts = mutableListOf<String>()
    private val runs =
        object : GoalRuns {
            override suspend fun blocked(): String? = null

            override fun mayStart() = true

            override fun enqueue(
                turn: Turn,
                goal: Goal,
                prompt: String,
            ): Boolean {
                prompts += prompt
                act(goal)
                return true
            }

            override fun state(turn: Turn) = RunState.Ended(true, "Her şey yolunda, hedefe ulaşıldı!", 30, 0)
        }
    private val words =
        object : WorkWords {
            override fun failed() = "f"

            override fun nothing() = "n"

            override fun stopped() = "Durdum"

            override fun hopeless() = "Az ihtimal"
        }
    private val work by lazy { GoalWork(goals, runs, RunLog(), { TurnLimits(perDay = 6, perGoal = 3) }, { false }, words, { now }, { ZoneOffset.UTC }) }

    private fun put(g: Goal) = goals.store.update { it.copy(goals = listOf(g)) }

    private fun only() = goals.store.open().goals.single()

    private fun turns() = goals.store.open().turns

    private fun live(days: Int) =
        repeat(days * 24) {
            now += 3_600_000
            runBlocking { work.tick(readings) }
        }

    private fun failing() = goal(MeterKind.DAYS_PER_WEEK, "sleep", perWeek = 5, id = "a", steps = listOf(Step(1, "Bakmak", Who.AGENT, every = 1, look = true))).copy(reviewedOn = TODAY)

    private val behind = Reading(Verdict.BEHIND, value = 2.0, target = 5.0, days = (1L..35).map { DayMark(TODAY.minusDays(36 - it), it % 7 in 1..3) })

    @Test fun `after three empty turns there is no fourth`() {
        put(failing())
        readings = mapOf("a" to behind)
        // The agent looks every day and says that all is well; the records say otherwise.
        act = { goals.stepDone(it.id, 1, "Her şey yolunda!") }
        live(20)
        assertEquals(3, turns().size)
        assertEquals(GoalState.STOPPED, only().state)
        assertEquals(StopReason.EMPTY_TURNS, only().stop)
        assertEquals("Durdum", only().log.last().text)
        assertNotNull("the user is told once", goals.news())
        goals.newsTold("a")
        assertNull(goals.news())
    }

    @Test fun `a goal that moves forward goes on`() {
        put(failing())
        act = { goals.stepDone(it.id, 1, "Baktım") }
        readings = mapOf("a" to behind.copy(verdict = Verdict.ON_TRACK))
        live(10)
        assertEquals(GoalState.ACTIVE, only().state)
        assertTrue(turns().size >= 9)
    }

    @Test fun `three plans that did not hold stop it, and so does the last day`() {
        val g = failing()
        assertEquals(StopReason.PLAN_CHANGES, Stops.reason(g.copy(plan = g.plan.copy(version = 4)), behind, TODAY))
        assertNull(Stops.reason(g.copy(plan = g.plan.copy(version = 4)), behind.copy(verdict = Verdict.ON_TRACK), TODAY))
        assertNull("counted anew after a restart", Stops.reason(g.copy(plan = g.plan.copy(version = 4), since = 4), behind, TODAY))
        assertEquals(StopReason.OUT_OF_TIME, Stops.reason(g.copy(due = TODAY.minusDays(1)), behind, TODAY))
        assertNull(Stops.reason(g.copy(due = TODAY), behind, TODAY))
    }

    @Test fun `reaching it ends the goal, whatever was tried before`() {
        put(failing().copy(empty = 3))
        readings = mapOf("a" to behind.copy(verdict = Verdict.DONE))
        live(1)
        assertEquals(GoalState.DONE, only().state)
        assertFalse(only().byWord)
        assertEquals(0, turns().size)
    }

    @Test fun `next to no chance is said once, before the last day`() {
        put(failing().copy(plan = Plan(1, emptyList())))
        readings = mapOf("a" to behind.copy(verdict = Verdict.UNKNOWN, chance = 0.04))
        live(2)
        assertEquals(1, only().log.count { it.text == "Az ihtimal" })
        assertEquals(GoalState.ACTIVE, only().state)
    }

    @Test fun `the smaller goal comes from what was really kept`() {
        assertEquals(Smaller.Days(3), Stops.smaller(failing(), behind, TODAY))
        assertEquals(Smaller.Days(1), Stops.smaller(failing(), behind.copy(days = emptyList()), TODAY))
        val saving = goal(MeterKind.SAVING, "7", id = "a", due = TODAY.plusDays(30))
        val ahead = Reading(Verdict.BEHIND, value = 2_300_000.0, target = 6_000_000.0, ahead = listOf(ForecastDay(TODAY.plusDays(30), 1.0, 5_160_000.0, 9.0)))
        assertEquals("rounded down to a thousand lira", Smaller.Target(5_100_000), Stops.smaller(saving, ahead, TODAY))
        assertEquals("the range ends under today's number, so more time instead", TODAY.plusDays(30 + 32), (Stops.smaller(saving, ahead.copy(ahead = emptyList()), TODAY) as Smaller.Later).due)
        assertEquals(Smaller.Plan, Stops.smaller(goal(MeterKind.STEPS_DONE), null, TODAY))
    }

    @Test fun `the smaller goal starts on Monday with a turn that plans it`() {
        put(failing().copy(state = GoalState.STOPPED, stop = StopReason.EMPTY_TURNS, empty = 3))
        goals.restart("a", Smaller.Days(3), "Haftada 3 geceye indir")
        val g = only()
        assertEquals(GoalState.ACTIVE, g.state)
        assertEquals(3, g.meter.perWeek)
        assertEquals(DayOfWeek.MONDAY, g.startedOn!!.dayOfWeek)
        assertTrue(g.startedOn > TODAY)
        assertEquals(0, g.empty)
        live(1)
        assertEquals(Wake.ANSWER, turns().first().wake)
        assertTrue(prompts.first(), "Haftada 3 geceye indir" in prompts.first())
    }

    @Test fun `only watching means no turn at all`() {
        put(failing().copy(state = GoalState.STOPPED, stop = StopReason.EMPTY_TURNS))
        goals.watch("a")
        readings = mapOf("a" to behind)
        live(10)
        assertEquals(GoalState.WATCHING, only().state)
        assertEquals(0, turns().size)
    }

    @Test fun `the weekly review comes once a week and is no failure while the records are fine`() {
        put(goal(MeterKind.SAVING, "7", id = "a").copy(reviewedOn = TODAY))
        readings = mapOf("a" to Reading(Verdict.ON_TRACK, value = 1.0, target = 2.0))
        live(6)
        assertEquals(0, turns().size)
        live(29)
        assertEquals(List(5) { Wake.REVIEW }, turns().map { it.wake })
        assertEquals(GoalState.ACTIVE, only().state)
    }

    @Test fun `reviews of a failing goal count as empty turns`() {
        put(goal(MeterKind.SAVING, "7", id = "a").copy(reviewedOn = TODAY, lagSeenOn = TODAY.plusDays(400)))
        readings = mapOf("a" to Reading(Verdict.BEHIND, value = 1.0, target = 2.0))
        live(60)
        assertEquals(3, turns().size)
        assertEquals(GoalState.STOPPED, only().state)
    }
}
