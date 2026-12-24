package dev.clavent.tools.automation

import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunRequest
import dev.clavent.automation.TaskRunState
import dev.clavent.automation.Trigger
import dev.clavent.mcp.Args
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class TaskEditTest {
    private val now = LocalDateTime.of(2026, 12, 5, 12, 0)
    private val task =
        AgentTask(id = "t1", name = "Altın", prompt = "Gram altını söyle", trigger = Trigger("daily", "09:00", null, null, null, null, null), allowedTools = listOf("notif_read"))

    private fun args(json: String) = Args(Json.parseToJsonElement(json) as JsonObject, TASK_UPDATE_KEYS)

    @Test fun onlyGivenFieldsChange() {
        val t = taskEdit(task, args("""{"id":"t1","prompt":"Gram ve çeyrek"}"""), now).getOrThrow()
        assertEquals("Gram ve çeyrek", t.prompt)
        assertEquals("Altın", t.name)
        assertEquals("09:00", t.trigger.time)
        assertEquals(listOf("notif_read"), t.allowedTools)
    }

    @Test fun aNewTriggerIsValidatedLikeCreate() {
        val t = taskEdit(task, args("""{"id":"t1","trigger":"interval","minutes":30}"""), now).getOrThrow()
        assertEquals("interval", t.trigger.type)
        assertEquals(30, t.trigger.minutes)
        assertTrue(taskEdit(task, args("""{"id":"t1","trigger":"interval","minutes":1}"""), now).isFailure)
    }

    @Test fun anEmptyConditionClearsIt() {
        val withCond = task.copy(condition = "düşerse")
        assertNull(taskEdit(withCond, args("""{"id":"t1","condition":""}"""), now).getOrThrow().condition)
    }

    @Test fun authorityChangesAreFlagged() {
        assertTrue(widensAuthority(task, task.copy(allowedTools = listOf("bash"))))
        assertTrue(widensAuthority(task, task.copy(prompt = "başka iş")))
        assertTrue(!widensAuthority(task, task.copy(name = "Altın fiyatı")))
    }

    @Test fun historyShowsNewestFirstWithIsoTimes() {
        fun run(
            id: String,
            seq: Long,
            state: TaskRunState,
        ) = QueuedTaskRun(id, "t1", TaskRunRequest("t1", "Altın", "p", "m"), state, createdAt = now.toEpochSecond(ZoneOffset.UTC) * 1000 + seq, sequence = seq, result = "sonuç $id")
        val out = renderHistory(listOf(run("a", 1, TaskRunState.SUCCEEDED), run("b", 2, TaskRunState.FAILED)), taskId = null, limit = 10, zone = ZoneOffset.UTC)
        assertTrue(out, out.indexOf("run b") < out.indexOf("run a"))
        assertTrue(out, out.contains("FAILED") && out.contains("2026-12-05T12:00"))
        assertEquals("No runs yet.", renderHistory(emptyList(), null, 10, ZoneOffset.UTC))
    }
}
