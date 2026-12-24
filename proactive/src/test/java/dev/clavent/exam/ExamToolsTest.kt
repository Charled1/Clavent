package dev.clavent.exam

import dev.clavent.goals.NO_ASK
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the agent can say and do about its own exam (ADR-0115). */
class ExamToolsTest {
    private var doc = ExamDoc()
    private val did = mutableListOf<String>()
    private val tools = examTools({ doc }, { did += "start" }, { did += "stop" }, { did += "auto $it" }).associateBy { it.name }

    private fun call(
        name: String,
        action: String? = null,
        task: String? = null,
    ): ToolResult =
        runBlocking {
            val tool = tools.getValue(name)
            val args = JsonObject(if (action == null) emptyMap() else mapOf("action" to JsonPrimitive(action)))
            if (task == null) tool.execute(args, NO_ASK) else withContext(TaskCalls.Grant(task, tools.keys)) { tool.execute(args, NO_ASK) }
        }

    private fun sat(
        id: String,
        wrong: Subject?,
    ) = Sitting(id, id, "m", 0, true, Subject.entries.map { Mark(it, if (it == wrong) Grade.WRONG else Grade.RIGHT, 10, 100) })

    @Test
    fun `it says the numbers and what broke`() {
        assertTrue("No finished sitting yet" in call("exam_list").text)
        doc = ExamDoc(done = listOf(sat("v1", null), sat("v2", Subject.JOIN)))
        val said = call("exam_list").text
        assertTrue(said, "version v2, model m: 9 of 10 right, 100 s, 1000 tokens; wrong: join; worse than before: join" in said)
        assertTrue(said, said.indexOf("v2") < said.indexOf("v1"))
    }

    @Test
    fun `it starts, stops and sets the night once`() {
        call("exam_set", "start")
        call("exam_set", "night_on")
        assertEquals(Effect.NO_CHANGE, call("exam_set", "stop").effect)
        assertEquals(Effect.NO_CHANGE, call("exam_set", "night_off").effect)
        doc = ExamDoc(auto = true, now = sat("v", null))
        assertEquals(Effect.NO_CHANGE, call("exam_set", "start").effect)
        call("exam_set", "stop")
        assertEquals(listOf("start", "auto true", "stop"), did)
    }

    @Test
    fun `no task and no job of the exam starts one`() {
        for (task in listOf(EXAM + "ab12", "goal:x", "auto-1")) assertEquals(Effect.FAILED, call("exam_set", "start", task).effect)
        assertTrue(did.isEmpty())
    }
}
