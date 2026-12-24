package dev.clavent.automation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** E2: what "Tasks in this chat" lists (spec 2026-11-28-chat-tasks-design, "Sayfa"). */
class ChatTasksTest {
    private fun task(
        id: String,
        origin: String?,
    ) = AgentTask(id = id, name = id, prompt = "p", trigger = Trigger("manual"), originSession = origin)

    private fun run(
        id: String,
        origin: String?,
        at: Long,
        seq: Long = 0,
    ) = QueuedTaskRun(
        id = id,
        taskId = id,
        request = TaskRunRequest(id = id, name = id, prompt = "p", model = "", originSession = origin),
        state = TaskRunState.SUCCEEDED,
        createdAt = at,
        sequence = seq,
    )

    @Test
    fun `only this chat's tasks and runs`() {
        val v = ChatTasks.of("s1", listOf(task("a", "s1"), task("b", "s2"), task("c", null)), listOf(run("r1", "s1", 1), run("r2", "s2", 2)))
        assertEquals(listOf("a"), v.tasks.map { it.id })
        assertEquals(listOf("r1"), v.runs.map { it.id })
    }

    @Test
    fun `a chat without a session lists nothing`() {
        val v = ChatTasks.of(null, listOf(task("c", null)), listOf(run("r", null, 1)))
        assertTrue(v.tasks.isEmpty() && v.runs.isEmpty())
    }

    @Test
    fun `runs newest first, then by sequence, at most the limit`() {
        val runs = (1..25).map { run("r$it", "s1", at = if (it > 20) 100 else it.toLong(), seq = it.toLong()) }
        val v = ChatTasks.of("s1", emptyList(), runs)
        assertEquals(20, v.runs.size)
        assertEquals(listOf("r25", "r24", "r23", "r22", "r21", "r20"), v.runs.take(6).map { it.id })
    }

    @Test
    fun `chat tasks strings exist in both languages`() {
        val keys =
            listOf(
                "chat_tasks_open", "chat_tasks_title", "chat_tasks_empty", "chat_tasks_created", "chat_tasks_started",
                "chat_tasks_run_now", "chat_tasks_open_automation", "chat_tasks_on", "chat_tasks_off", "chat_tasks_never",
                "run_state_queued", "run_state_running", "run_state_succeeded", "run_state_failed", "run_state_cancelled",
                "chat_tasks_result", "chat_tasks_copy", "chat_tasks_started_toast",
            )
        listOf("values", "values-tr").forEach { d ->
            val xml = File("src/main/res/$d/strings_chat.xml").readText()
            keys.forEach { assertTrue("$d: $it", xml.contains("name=\"$it\"")) }
        }
    }
}
