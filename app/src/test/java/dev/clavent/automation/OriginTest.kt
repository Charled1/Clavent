package dev.clavent.automation

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** E2: which chat a task or run belongs to (spec 2026-11-28-chat-tasks-design, "Köken"). */
class OriginTest {
    @Test
    fun `only a busy chat with nothing in the background binds`() {
        assertEquals("s1", Origin.of(chatBusy = true, chatSession = "s1", backgroundRunning = false))
        assertNull(Origin.of(chatBusy = true, chatSession = "s1", backgroundRunning = true))
        assertNull(Origin.of(chatBusy = false, chatSession = "s1", backgroundRunning = false))
        assertNull(Origin.of(chatBusy = true, chatSession = null, backgroundRunning = false))
        assertNull(Origin.of(chatBusy = true, chatSession = " ", backgroundRunning = false))
    }

    private val json = Json { ignoreUnknownKeys = true }

    @Test
    fun `records written before E2 read with no origin`() {
        val task = json.decodeFromString<AgentTask>("""{"id":"a","name":"n","prompt":"p","trigger":{"type":"manual"}}""")
        assertNull(task.originSession)
        val req = json.decodeFromString<TaskRunRequest>("""{"id":"a","name":"n","prompt":"p","model":""}""")
        assertNull(req.originSession)
    }

    @Test
    fun `the next template step keeps the first step's origin and route`() {
        val t = TaskTemplate("t", "Report", listOf(TaskStep("a", "do a"), TaskStep("b", "do b")), allowedTools = listOf("bash"))
        val first =
            TaskRunRequest(
                id = "template:t",
                name = "Report",
                prompt = "x",
                model = "m",
                engine = "dsh",
                routeProvider = "deepseek",
                routeModel = "v4",
                templateId = "t",
                stepIndex = 0,
                chainId = "c1",
                templateSnapshot = t,
                originSession = "s1",
            )
        val next = nextStepRequest(first, t, 1, "c1", "out") { i, n, s, prev -> "$i/$n ${s.prompt} $prev" }
        assertEquals("s1", next.originSession)
        assertEquals("deepseek", next.routeProvider)
        assertEquals("v4", next.routeModel)
        assertEquals("c1", next.chainId)
        assertEquals(1, next.stepIndex)
        assertEquals("Report · 2/2", next.name)
        assertEquals("1/2 do b out", next.prompt)
        assertEquals(listOf("bash"), next.allowedTools)
    }
}
