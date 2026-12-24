package dev.clavent.goals

import dev.clavent.health.HealthMetric
import dev.clavent.health.HealthToday
import dev.clavent.signal.Area
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate

/** A goal must never show another number than the area it is measured in. */
class GoalRecordsTest {
    @get:Rule val folder = TemporaryFolder()

    private lateinit var life: GoalLife

    @Before
    fun setUp() {
        life = GoalLife(folder.root)
    }

    private fun goal(meter: Meter) =
        Goal("g", "x", "x", meter, GoalState.ACTIVE, Plan(1, emptyList()), 1, startedOn = life.today.minusDays(28))

    private fun read(meter: Meter) = runBlocking { life.meters.read(goal(meter), life.today) }

    @Test
    fun `saving is the budget page's own number, and its past ends there`() {
        val plan = life.money.snapshot().goals.single()
        val r = read(Meter(MeterKind.SAVING, "7"))
        assertEquals(plan.view.saved.toDouble(), r.value!!, 0.0)
        assertEquals(plan.view.goal.target.toDouble(), r.target!!, 0.0)
        assertEquals(plan.view.goal.due, r.until)
        // Yesterday's end plus today's records is today's number.
        val yesterday = r.past[r.past.size - 2]
        assertEquals(life.today.minusDays(1), yesterday.day)
        val spentToday = life.entries.filter { it.date == life.today }.sumOf { it.amount }
        assertEquals(r.value!!, yesterday.value - spentToday, 0.0)
        assertNotNull(r.chance)
    }

    @Test
    fun `every day's balance is the one the budget keeps`() {
        val all = life.book.balances(LocalDate.of(2026, 8, 20), life.today)
        assertEquals(LocalDate.of(2026, 9, 1), all.keys.min())
        for ((d, v) in all) assertEquals("$d", life.book.balanceAt(d), v)
    }

    @Test
    fun `a saving that rests on a holding shows no invented past`() {
        life.savings.replaceAll { it.copy(assetId = 3) }
        val r = read(Meter(MeterKind.SAVING, "7"))
        assertEquals(1, r.past.size)
        assertNull(r.chance)
    }

    @Test
    fun `a category is the period page's own number, day by day`() {
        val use = life.book.view(life.today).categories.first { it.name == "Yemek" }
        val r = read(Meter(MeterKind.CATEGORY_LIMIT, "yemek"))
        assertEquals(use.spent.toDouble(), r.value!!, 0.0)
        assertEquals(use.limit!!.toDouble(), r.target!!, 0.0)
        assertEquals(use.spent.toDouble(), r.past.last().value, 0.0)
        life.limits.clear()
        assertEquals(Unknown.NO_SOURCE, read(Meter(MeterKind.CATEGORY_LIMIT, "Yemek")).unknown)
    }

    @Test
    fun `health days are counted against Health's own goal and total`() {
        life.prefs.accept(HealthMetric.WATER, 2_000.0)
        for (back in 1L..7L) life.day(HealthMetric.WATER, back, if (back % 2 == 0L) 2_250.0 else null)
        val r = read(Meter(MeterKind.DAYS_PER_WEEK, "water", 3))
        assertEquals(3.0, r.value!!, 0.0)
        assertEquals(25, r.days.count { it.met == null })
        val at = life.today.minusDays(2)
        val rows = runBlocking { life.health.between(HealthMetric.WATER, 0, Long.MAX_VALUE) }
        val total = HealthToday.todayTotal(rows, at.atTime(20, 0).atZone(life.zone).toInstant().toEpochMilli(), life.zone)
        assertTrue(total >= life.prefs.goal(HealthMetric.WATER)!!)
        life.prefs.accept(HealthMetric.WATER, 3_000.0)
        assertEquals(0.0, read(Meter(MeterKind.DAYS_PER_WEEK, "water", 3)).value!!, 0.0)
    }

    @Test
    fun `an area that is switched off is not read`() {
        life.closed += listOf(Area.BUDGET, Area.HEALTH)
        for (m in listOf(Meter(MeterKind.SAVING, "7"), Meter(MeterKind.CATEGORY_LIMIT, "Yemek"), Meter(MeterKind.DAYS_PER_WEEK, "water", 3))) {
            assertEquals(Unknown.NO_SOURCE, read(m).unknown)
        }
    }
}
