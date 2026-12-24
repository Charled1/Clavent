package dev.clavent.mcp

import dev.clavent.policy.PolicyEngine
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The call observer the route recorder listens on (plan 2026-11-27-nav-paths Task 2). */
class McpHandlerObserverTest {
    private class Tool(override val group: String = "screen") : PhoneTool {
        var runs = 0
        override val name = "screen_tap"
        override val description = ""
        override val inputSchema = JsonObject(emptyMap())
        override val risk = Risk.READ
        override val needsUnlock = false

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ): ToolResult {
            runs++
            return ToolResult("Tapped [Ali]", Effect.CHANGED)
        }
    }

    private data class Seen(val name: String, val effect: Effect, val inTask: Boolean, val refused: Boolean)

    private val seen = mutableListOf<Seen>()
    private val observer = CallObserver { n, _, r, t, f -> seen += Seen(n, r.effect, t, f) }
    private val args = JsonObject(mapOf("node" to JsonPrimitive("e3")))

    @Test
    fun `observer sees each call once with its result`() =
        runBlocking {
            val tool = Tool()
            val r = McpHandler(listOf(tool), testPolicy(), observer = observer).call("screen_tap", args)
            assertEquals(Effect.CHANGED, r.effect)
            assertEquals(listOf(Seen("screen_tap", Effect.CHANGED, inTask = false, refused = false)), seen)
        }

    @Test
    fun `a policy refusal is reported as refused`() =
        runBlocking {
            val tool = Tool()
            val policy = PolicyEngine(FakeGuard(), FakeApprovals(), disabledGroups = { setOf("screen") })
            McpHandler(listOf(tool), policy, observer = observer).call("screen_tap", args)
            assertEquals(0, tool.runs)
            assertTrue(seen.single().refused)
        }

    @Test
    fun `task grant marks the call as in task`() =
        runBlocking {
            val handler = McpHandler(listOf(Tool()), testPolicy(), grantIsLive = { true }, observer = observer)
            withContext(TaskCalls.Grant("t1", setOf("screen_tap"))) { handler.call("screen_tap", args) }
            assertTrue(seen.single().inTask)
            assertFalse(seen.single().refused)
        }
}
