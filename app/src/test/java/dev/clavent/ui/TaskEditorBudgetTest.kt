package dev.clavent.ui

import dev.clavent.automation.AgentTask
import dev.clavent.automation.Trigger
import dev.clavent.automation.WakeBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** B4: the task editor edits the wake budget directly (the user's own edits never need a card). */
class TaskEditorBudgetTest {
    private val task =
        AgentTask(
            id = "t1",
            name = "Altın",
            prompt = "Gram altını söyle",
            trigger = Trigger("daily", time = "09:00"),
            budget = WakeBudget(maxRunsPerDay = 6, maxAlarmsPerDay = 3, minGapMinutes = 30, batteryFloor = 25),
            expiresAt =
                LocalDateTime.of(2026, 12, 20, 9, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        )

    @Test fun theBudgetHolderStartsFromTheSavedTask() {
        val holder = TaskBudgetEditorState(task)
        assertEquals("6", holder.maxRuns)
        assertEquals("3", holder.maxAlarms)
        assertEquals("30", holder.minGap)
        assertEquals("25", holder.batteryFloor)
        assertFalse(holder.quietEnabled)
        assertFalse(holder.allowScreenOff)
        assertTrue(holder.expiresEnabled)
        assertEquals(LocalDate.of(2026, 12, 20), holder.expiryDate)
        assertEquals("09:30", holder.expiryTime)
        assertEquals(task.budget, holder.wakeBudget)
        assertEquals(task.expiresAt, holder.expiresAt)
    }

    @Test fun editsFlowIntoTheBudgetAndAnInvalidFieldBlocksSaving() {
        val holder = TaskBudgetEditorState(task)
        holder.maxRuns = "2"
        holder.quietEnabled = true
        holder.quietFrom = "23:00"
        holder.quietTo = "07:00"
        assertEquals(2, holder.wakeBudget?.maxRunsPerDay)
        assertEquals("23:00", holder.wakeBudget?.quietFrom)
        assertEquals("07:00", holder.wakeBudget?.quietTo)
        assertTrue(holder.valid)
        holder.maxRuns = "çok"
        assertNull(holder.wakeBudget)
        assertFalse(holder.valid)
        holder.maxRuns = "99999"
        assertFalse(holder.valid)
    }

    @Test fun switchingExpiryOffClearsItAndOnSetsIt() {
        val holder = TaskBudgetEditorState(task)
        holder.expiresEnabled = false
        assertNull(holder.expiresAt)
        holder.expiresEnabled = true
        holder.expiryDate = LocalDate.of(2027, 1, 2)
        holder.expiryTime = "18:45"
        val expected =
            LocalDateTime.of(2027, 1, 2, 18, 45).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(expected, holder.expiresAt)
    }

    @Test fun theEditorBuildsTheBudgetIntoTheSavedTask() {
        val state = TaskEditorState(task)
        state.budget.maxRuns = "1"
        state.budget.expiresEnabled = false
        val saved = state.build()
        assertEquals(1, saved.budget.maxRunsPerDay)
        assertNull(saved.expiresAt)
        state.budget.maxRuns = "yok"
        assertFalse(state.canSave)
    }

    @Test fun theBudgetSectionIsOnTheTimelineWithBothLanguages() {
        val page = File("src/main/java/dev/clavent/ui/TaskEditorPage.kt").readText()
        assertTrue(page.contains("BudgetSection("))
        val section = File("src/main/java/dev/clavent/ui/TaskEditorBudget.kt").readText()
        assertTrue(section.contains("R.string.task_section_budget"))
        for (dir in listOf("values", "values-tr")) {
            val xml = File("src/main/res/$dir/strings_auto.xml").readText()
            listOf(
                "task_section_budget",
                "task_budget_max_runs",
                "task_budget_max_alarms",
                "task_budget_min_gap",
                "task_budget_battery",
                "task_budget_quiet_desc",
                "task_budget_screen_off",
                "task_budget_expiry",
                "task_budget_expiry_desc",
            ).forEach { assertTrue("$dir/$it", xml.contains("name=\"$it\"")) }
        }
    }
}
