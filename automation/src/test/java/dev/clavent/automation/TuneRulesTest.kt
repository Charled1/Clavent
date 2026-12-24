package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** B4: "daralt serbest / genişlet kart" — tightening a task's own budget/schedule is free, widening asks. */
class TuneRulesTest {
    private fun task(
        budget: WakeBudget = WakeBudget(),
        trigger: Trigger = Trigger("daily", time = "09:00"),
        expiresAt: Long? = null,
    ) = AgentTask(
        id = "t1",
        name = "Görev",
        prompt = "Yap",
        trigger = trigger,
        budget = budget,
        origin = TaskOrigin.AGENT,
        expiresAt = expiresAt,
    )

    private fun fields(
        old: AgentTask,
        new: AgentTask,
    ): List<String> = TuneRules.wideningChanges(old, new).map { it.field }

    @Test fun `no change widens nothing`() {
        val t = task(expiresAt = 1_000L)
        assertFalse(TuneRules.widens(t, t.copy()))
        assertTrue(TuneRules.wideningChanges(t, t.copy()).isEmpty())
    }

    @Test fun `fewer daily runs narrows, more runs widens`() {
        val old = task(budget = WakeBudget(maxRunsPerDay = 12, maxAlarmsPerDay = 6))
        assertFalse(TuneRules.widens(old, old.copy(budget = old.budget.copy(maxRunsPerDay = 4))))
        val widened = TuneRules.wideningChanges(old, old.copy(budget = old.budget.copy(maxRunsPerDay = 20)))
        assertEquals(listOf("budget.maxRunsPerDay"), widened.map { it.field })
        assertEquals("12", widened.single().oldValue)
        assertEquals("20", widened.single().newValue)
        assertFalse(TuneRules.widens(old, old.copy(budget = old.budget.copy(maxAlarmsPerDay = 2))))
        assertTrue(TuneRules.widens(old, old.copy(budget = old.budget.copy(maxAlarmsPerDay = 9))))
    }

    @Test fun `a longer minimum gap narrows, a shorter gap widens`() {
        val old = task(budget = WakeBudget(minGapMinutes = 30))
        assertFalse(TuneRules.widens(old, old.copy(budget = old.budget.copy(minGapMinutes = 60))))
        val widened = TuneRules.wideningChanges(old, old.copy(budget = old.budget.copy(minGapMinutes = 15)))
        assertEquals(listOf("budget.minGapMinutes"), widened.map { it.field })
        assertEquals("30", widened.single().oldValue)
        assertEquals("15", widened.single().newValue)
    }

    @Test fun `a higher battery floor narrows, a lower one widens`() {
        val old = task(budget = WakeBudget(batteryFloor = 20))
        assertFalse(TuneRules.widens(old, old.copy(budget = old.budget.copy(batteryFloor = 40))))
        assertTrue(TuneRules.widens(old, old.copy(budget = old.budget.copy(batteryFloor = 5))))
    }

    @Test fun `allowing screen-off wakes widens, forbidding them narrows`() {
        val old = task(budget = WakeBudget(allowScreenOff = false))
        assertTrue(TuneRules.widens(old, old.copy(budget = old.budget.copy(allowScreenOff = true))))
        assertFalse(TuneRules.widens(old.copy(budget = WakeBudget(allowScreenOff = true)), old))
    }

    @Test fun `quiet hours widen only when a once-quiet minute stops being quiet`() {
        val open = task()
        val night = WakeBudget(quietFrom = "22:00", quietTo = "08:00")
        assertFalse(TuneRules.widens(open, open.copy(budget = night)))
        assertTrue(TuneRules.widens(open.copy(budget = night), open))
        // A strictly larger window narrows; a shifted window frees 22:00-22:30, so it widens.
        val wider = WakeBudget(quietFrom = "21:00", quietTo = "09:00")
        assertFalse(TuneRules.widens(open.copy(budget = night), open.copy(budget = wider)))
        val shifted = WakeBudget(quietFrom = "22:30", quietTo = "08:30")
        assertTrue(TuneRules.widens(open.copy(budget = night), open.copy(budget = shifted)))
        val smaller = WakeBudget(quietFrom = "23:00", quietTo = "07:00")
        assertTrue(TuneRules.widens(open.copy(budget = night), open.copy(budget = smaller)))
    }

    @Test fun `an earlier expiry narrows, a later expiry or renewal widens`() {
        val soon = 100_000L
        val later = 500_000L
        val unset = task(expiresAt = null)
        assertFalse(TuneRules.widens(unset, unset.copy(expiresAt = soon)))
        val bounded = task(expiresAt = soon)
        assertTrue(TuneRules.widens(bounded, bounded.copy(expiresAt = null)))
        assertFalse(TuneRules.widens(bounded.copy(expiresAt = later), bounded))
        assertTrue(TuneRules.widens(bounded, bounded.copy(expiresAt = later)))
        // Renewing an already expired task moves its expiry later: a widening.
        val expired = task(expiresAt = 1_000L)
        assertTrue(TuneRules.widens(expired, expired.copy(expiresAt = later)))
    }

    @Test fun `a longer interval narrows, a shorter interval widens`() {
        val every30 = task(trigger = Trigger("interval", minutes = 30))
        val every60 = task(trigger = Trigger("interval", minutes = 60))
        assertFalse(TuneRules.widens(every30, every60))
        val widened = TuneRules.wideningChanges(every60, every30)
        assertEquals(listOf("trigger.minutes"), widened.map { it.field })
        assertEquals("60", widened.single().oldValue)
        assertEquals("30", widened.single().newValue)
    }

    @Test fun `any other trigger change widens`() {
        val daily = task()
        assertTrue(TuneRules.widens(daily, daily.copy(trigger = Trigger("daily", time = "10:00"))))
        assertTrue(TuneRules.widens(daily, daily.copy(trigger = Trigger("interval", minutes = 240))))
        val weekly = daily.copy(trigger = Trigger("weekly", time = "09:00", days = listOf(1)))
        assertEquals(listOf("trigger"), fields(daily, weekly))
    }

    @Test fun `mixed changes report only the widening fields`() {
        val old = task(budget = WakeBudget(maxRunsPerDay = 12, minGapMinutes = 15), expiresAt = 500_000L)
        val new =
            old.copy(
                budget = WakeBudget(maxRunsPerDay = 24, minGapMinutes = 60),
                expiresAt = 100_000L,
            )
        assertEquals(listOf("budget.maxRunsPerDay"), fields(old, new))
        // The card text carries the old and new value of the widening field.
        val text = TuneRules.wideningChanges(old, new).single().toString()
        assertTrue(text, text.contains("12"))
        assertTrue(text, text.contains("24"))
    }
}
