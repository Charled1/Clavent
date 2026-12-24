package dev.clavent.mcp

import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

/** D.14: a paused gate holds every phone tool call before it runs. */
class McpPauseTest {
    private val gate = PauseGate()
    private var runs = 0
    private val tool =
        object : PhoneTool {
            override val name = "w"
            override val description = "test\nPolicy: test."
            override val inputSchema = JsonObject(emptyMap())
            override val risk = Risk.WRITE
            override val needsUnlock = false
            override val group = "test"

            override suspend fun execute(
                args: JsonObject,
                ctx: ToolContext,
            ): ToolResult {
                runs++
                return ToolResult("ran", Effect.CHANGED)
            }
        }
    private val handler =
        McpHandler(listOf(tool), testPolicy(approvals = FakeApprovals()), pause = gate, stoppedText = { "stopped" })

    @Test
    fun `paused call runs only after resume`() =
        runBlocking {
            gate.pause()
            val r = async { handler.call("w", JsonObject(emptyMap())) }
            delay(50)
            assertFalse(r.isCompleted)
            assertEquals(0, runs)
            gate.resume()
            assertEquals(Effect.CHANGED, withTimeout(1000) { r.await() }.effect)
            assertEquals(1, runs)
        }

    @Test
    fun `stopped while paused returns failed and tool never runs`() =
        runBlocking {
            gate.pause()
            val r = async { handler.call("w", JsonObject(emptyMap())) }
            delay(20)
            gate.stop()
            val res = withTimeout(1000) { r.await() }
            assertEquals(Effect.FAILED, res.effect)
            assertEquals("stopped", res.text)
            assertEquals(0, runs)
        }
}
