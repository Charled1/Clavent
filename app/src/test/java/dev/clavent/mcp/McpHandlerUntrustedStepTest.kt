package dev.clavent.mcp

import dev.clavent.policy.Approvals
import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Connector steps carrying notification text: WRITE asks, READ does not, the rest never run. */
class McpHandlerUntrustedStepTest {
    private class RecordingApprovals(var answer: Boolean = true) : Approvals {
        val requests = mutableListOf<Triple<String, String, String>>()
        val alwaysAskSeen = mutableListOf<Boolean>()

        override suspend fun request(
            tool: String,
            title: String,
            detail: String,
        ): Boolean {
            requests += Triple(tool, title, detail)
            alwaysAskSeen += currentCoroutineContext()[TaskCalls.AlwaysAsk] != null
            return answer
        }
    }

    private class Tool(
        override val name: String,
        override val risk: Risk,
        override val verb: String = name,
    ) : PhoneTool {
        override val description = "test\nPolicy: test."
        override val inputSchema = JsonObject(emptyMap())
        override val needsUnlock = false
        override val group = "test"

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult = ToolResult("ran", Effect.CHANGED)

        override fun summarize(args: JsonObject): String = "summary:${args["content"]?.jsonPrimitive?.content}"
    }

    private val args = JsonObject(mapOf("content" to JsonPrimitive("fatura")))

    private fun handler(
        approvals: RecordingApprovals,
        vararg tools: PhoneTool,
    ) = McpHandler(tools.toList(), PolicyEngine(FakeGuard(), approvals))

    @Test fun `a WRITE step asks with the tool verb and summary inside AlwaysAsk`() {
        val approvals = RecordingApprovals(answer = false)
        val h = handler(approvals, Tool("files_save", Risk.WRITE, verb = "Save the file"))
        assertEquals(Risk.WRITE, h.riskOf("files_save"))
        assertFalse(runBlocking { h.askUntrustedStep("files_save", args) })
        assertEquals(1, approvals.requests.size)
        val (tool, title, detail) = approvals.requests.single()
        assertEquals("files_save", tool)
        assertEquals("Clavent: Save the file", title)
        assertEquals("summary:fatura", detail)
        assertEquals(listOf(true), approvals.alwaysAskSeen)
    }

    @Test fun `a READ step needs no card and dangerous or unknown tools are refused without one`() {
        val approvals = RecordingApprovals()
        val h = handler(approvals, Tool("notification_read", Risk.READ), Tool("shell", Risk.DANGEROUS))
        assertTrue(runBlocking { h.askUntrustedStep("notification_read", args) })
        assertFalse(runBlocking { h.askUntrustedStep("shell", args) })
        assertFalse(runBlocking { h.askUntrustedStep("no_such_tool", args) })
        assertEquals(null, h.riskOf("no_such_tool"))
        assertTrue(approvals.requests.isEmpty())
    }
}
