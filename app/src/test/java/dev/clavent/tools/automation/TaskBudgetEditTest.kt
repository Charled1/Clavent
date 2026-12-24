package dev.clavent.tools.automation

import dev.clavent.automation.AgentTask
import dev.clavent.automation.TaskOrigin
import dev.clavent.automation.Trigger
import dev.clavent.automation.WakeBudget
import dev.clavent.mcp.Args
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

/** B4: task_update budget/expiry args, and widensAuthority following the daralt/genişlet rule. */
class TaskBudgetEditTest {
    private val now = LocalDateTime.of(2026, 12, 5, 12, 0)
    private val task =
        AgentTask(
            id = "t1",
            name = "Altın",
            prompt = "Gram altını söyle",
            trigger = Trigger("daily", time = "09:00"),
            origin = TaskOrigin.AGENT,
            expiresAt = now.plusDays(7).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
        )

    private fun args(json: String) = Args(Json.parseToJsonElement(json) as JsonObject, TASK_UPDATE_KEYS)

    private fun edited(json: String) = taskEdit(task, args(json), now).getOrThrow()

    @Test fun budgetFieldsApply() {
        val t =
            edited(
                """{"id":"t1","max_runs_per_day":4,"max_alarms_per_day":2,"min_gap_minutes":45,""" +
                    """"battery_floor":35,"allow_screen_off":true,"quiet_from":"22:00","quiet_to":"08:00"}""",
            )
        assertEquals(WakeBudget(4, 2, 45, "22:00", "08:00", 35, true), t.budget)
    }

    @Test fun omittedBudgetFieldsStay() {
        val t = edited("""{"id":"t1","name":"Altın fiyatı"}""")
        assertEquals(task.budget, t.budget)
        assertEquals(task.expiresAt, t.expiresAt)
    }

    @Test fun expiryParsesAndEmptyClears() {
        val expected =
            LocalDateTime.of(2026, 12, 20, 9, 30).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        assertEquals(expected, edited("""{"id":"t1","expires_at":"2026-12-20 09:30"}""").expiresAt)
        assertNull(edited("""{"id":"t1","expires_at":""}""").expiresAt)
        assertNull(edited("""{"id":"t1","quiet_from":"","quiet_to":""}""").budget.quietFrom)
    }

    @Test fun invalidBudgetFieldsFail() {
        assertTrue(taskEdit(task, args("""{"id":"t1","max_runs_per_day":-1}"""), now).isFailure)
        assertTrue(taskEdit(task, args("""{"id":"t1","max_alarms_per_day":-2}"""), now).isFailure)
        assertTrue(taskEdit(task, args("""{"id":"t1","min_gap_minutes":-5}"""), now).isFailure)
        assertTrue(taskEdit(task, args("""{"id":"t1","battery_floor":101}"""), now).isFailure)
        assertTrue(taskEdit(task, args("""{"id":"t1","quiet_from":"25:00"}"""), now).isFailure)
        assertTrue(taskEdit(task, args("""{"id":"t1","quiet_to":"08:60"}"""), now).isFailure)
        assertTrue(taskEdit(task, args("""{"id":"t1","expires_at":"yarın"}"""), now).isFailure)
    }

    @Test fun tighteningByToolNeedsNoCardButWideningDoes() {
        // Tightening: fewer runs, longer gap, earlier expiry, longer interval.
        val tightened =
            edited(
                """{"id":"t1","max_runs_per_day":3,"min_gap_minutes":60,"expires_at":"2026-12-10 09:00"}""",
            )
        assertFalse(widensAuthority(task, tightened))
        val intervalTightened =
            taskEdit(
                task.copy(trigger = Trigger("interval", minutes = 30)),
                args("""{"id":"t1","minutes":60}"""),
                now,
            ).getOrThrow()
        assertFalse(widensAuthority(task.copy(trigger = Trigger("interval", minutes = 30)), intervalTightened))
        // Widening: more runs, shorter gap, later expiry, shorter interval.
        assertTrue(widensAuthority(task, edited("""{"id":"t1","max_runs_per_day":99}""")))
        assertTrue(widensAuthority(task, edited("""{"id":"t1","min_gap_minutes":5}""")))
        assertTrue(widensAuthority(task, edited("""{"id":"t1","expires_at":"2027-01-05 09:00"}""")))
        val intervalWidened =
            taskEdit(task, args("""{"id":"t1","trigger":"interval","minutes":15}"""), now).getOrThrow()
        assertTrue(widensAuthority(task, intervalWidened))
    }

    @Test fun wideningIsFlaggedForUserTasksToo() {
        // The budget only gates agent tasks, but an agent loosening a user task's stored
        // limits still goes through the card: never ask less than the rule requires.
        val userTask = task.copy(origin = TaskOrigin.USER)
        val loosened = taskEdit(userTask, args("""{"id":"t1","max_runs_per_day":99}"""), now).getOrThrow()
        assertTrue(widensAuthority(userTask, loosened))
    }
}
