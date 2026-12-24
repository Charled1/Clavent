package dev.clavent.mcp

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** R25: a phone tool that hangs is cut off after its run limit; time spent on the user's approval card is not counted. */
class McpHandlerDeadlineTest {
    private val approvals = FakeApprovals()
    private val ledger = UnknownLedger()
    private val args: JsonObject = Json.parseToJsonElement("""{"node":"n3"}""").jsonObject

    private fun handler(vararg tools: PhoneTool) =
        McpHandler(tools.toList(), testPolicy(approvals = approvals), ledger = ledger, runLimitMs = 150)

    private class Tool(
        override val name: String,
        override val risk: Risk,
        private val body: suspend (ToolContext) -> ToolResult,
    ) : PhoneTool {
        override val description = "test\nPolicy: test."
        override val inputSchema = JsonObject(emptyMap())
        override val needsUnlock = false
        override val group = "test"

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ) = body(ctx)
    }

    private val hang: suspend (ToolContext) -> ToolResult = {
        CompletableDeferred<Unit>().await()
        ToolResult("never", Effect.CHANGED)
    }

    @Test
    fun `a hanging read is cut off and fails`() {
        val r = runBlocking { handler(Tool("r", Risk.READ, hang)).call("r", args) }
        assertEquals(Effect.FAILED, r.effect)
        assertTrue(r.text, r.text.contains("did not finish within"))
    }

    @Test
    fun `a hanging write is cut off as unknown and its repeat is asked first`() {
        val r = runBlocking { handler(Tool("w", Risk.WRITE, hang)).call("w", args) }
        assertEquals(Effect.UNKNOWN, r.effect)
        assertTrue(ledger.contains("chat", "w", args))
    }

    @Test
    fun `waiting on the approval card does not count against the limit`() {
        approvals.wait = 400
        val r =
            runBlocking {
                handler(
                    Tool("w", Risk.WRITE) { ctx ->
                        if (ctx.requestApproval("Turn on?", "")) ToolResult("on", Effect.CHANGED) else ToolResult("no", Effect.NEEDS_USER)
                    },
                ).call("w", args)
            }
        assertEquals(Effect.CHANGED, r.effect)
    }

    @Test
    fun `a tool that is asked to wait gets that wait plus a margin`() {
        val waitArgs = Json.parseToJsonElement("""{"timeoutMs":600000}""").jsonObject
        assertEquals(600_000L + RunDeadline.MARGIN_MS, RunDeadline.limitFor(waitArgs, 180_000))
        assertEquals(RunDeadline.MAX_WAIT_MS + RunDeadline.MARGIN_MS, RunDeadline.limitFor(Json.parseToJsonElement("""{"timeoutMs":99999999999}""").jsonObject, 180_000))
        assertEquals(180_000L, RunDeadline.limitFor(args, 180_000))
        assertEquals(180_000L, RunDeadline.limitFor(Json.parseToJsonElement("""{"timeoutMs":"x"}""").jsonObject, 180_000))
    }
}
