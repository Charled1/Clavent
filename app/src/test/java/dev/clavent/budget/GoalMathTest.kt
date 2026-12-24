package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.YearMonth

/**
 * User decisions 2026-12-06: goals are not fed by hand. What is left of the main balance counts towards them in their
 * order (the user tells Clavent the order and a fixed share); a linked investment's value adds to its goal. Spending lowers
 * the main balance and so the goals, the last in order first.
 */
class GoalMathTest {
    private fun goal(
        id: Long,
        target: Long,
        priority: Int,
        share: Long? = null,
        asset: Long? = null,
        due: LocalDate? = null,
    ) = SavingGoal(id, "g$id", "other", target, due, priority, share, asset, 0)

    @Test
    fun `the main balance fills goals in order and what is left is free`() {
        val (views, free) = GoalMath.allocate(10_000, listOf(goal(2, 300_000, 2), goal(1, 9_000, 1)), { null })
        assertEquals(listOf(1L, 2L), views.map { it.goal.id })
        assertEquals(9_000, views[0].fromMain)
        assertEquals(1_000, views[1].fromMain)
        assertEquals(0, free)
    }

    @Test
    fun `a fixed share caps what a goal takes from the main balance`() {
        val (views, free) = GoalMath.allocate(20_000, listOf(goal(1, 300_000, 1, share = 3_000), goal(2, 9_000, 2)), { null })
        assertEquals(3_000, views[0].fromMain)
        assertEquals(9_000, views[1].fromMain)
        assertEquals(8_000, free)
    }

    @Test
    fun `a linked investment adds to its goal and lowers what it needs from the main balance`() {
        val (views, free) = GoalMath.allocate(10_000, listOf(goal(1, 9_000, 1, asset = 7)), { if (it == 7L) 5_400 else null })
        assertEquals(5_400, views[0].fromInvest)
        assertEquals(3_600, views[0].fromMain)
        assertEquals(9_000, views[0].saved)
        assertEquals(6_400, free)
    }

    @Test
    fun `spending lowers the last goal first, and a negative main balance fills nothing`() {
        val goals = listOf(goal(1, 9_000, 1), goal(2, 300_000, 2))
        assertEquals(listOf(9_000L, 0L), GoalMath.allocate(9_000, goals, { null }).first.map { it.fromMain })
        assertEquals(listOf(0L, 0L), GoalMath.allocate(-500, goals, { null }).first.map { it.fromMain })
    }

    @Test
    fun `with a date the goal says what it needs per month, without one when it fills at this pace`() {
        val now = YearMonth.of(2026, 12)
        val dated = goal(1, 300_000, 1, due = LocalDate.of(2028, 6, 1))
        val (views, _) = GoalMath.allocate(8_400, listOf(dated, goal(2, 9_000, 2)), { null })
        val plans = GoalMath.plan(views, pace = 4_100, now = now)
        assertEquals(16_200L, plans[0].monthlyNeeded)
        assertNull(plans[1].monthlyNeeded)
        // Goal 2 waits for goal 1 (291.600 left) then needs 9.000: 300.600 / 4.100 → 74 months.
        assertEquals(now.plusMonths(74), plans[1].eta)
    }

    @Test
    fun `no saving pace means no estimated date`() {
        val (views, _) = GoalMath.allocate(0, listOf(goal(1, 9_000, 1)), { null })
        assertNull(GoalMath.plan(views, pace = 0, now = YearMonth.of(2026, 12))[0].eta)
    }

    @Test
    fun `a full goal is done now`() {
        val (views, _) = GoalMath.allocate(9_000, listOf(goal(1, 9_000, 1)), { null })
        val p = GoalMath.plan(views, pace = 0, now = YearMonth.of(2026, 12))[0]
        assertEquals(100, p.percent)
        assertEquals(YearMonth.of(2026, 12), p.eta)
    }
}
