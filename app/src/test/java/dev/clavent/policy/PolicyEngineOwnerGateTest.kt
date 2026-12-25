package dev.clavent.policy

import dev.clavent.mcp.FakeApprovals
import dev.clavent.mcp.FakeGuard
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0053: the owner gate runs before the PIN unlocker, and only for chat calls. */
class PolicyEngineOwnerGateTest {
    private fun tool(unlock: Boolean = true) =
        object : PhoneTool {
            override val name = "screen_tap"
            override val description = ""
            override val inputSchema = JsonObject(emptyMap())
            override val risk = Risk.WRITE
            override val needsUnlock = unlock
            override val group = "screen"

            override suspend fun execute(
                args: JsonObject,
                ctx: ToolContext,
            ): ToolResult = error("unused")
        }

    @Test fun `a refused owner check stops the call before the unlocker`() =
        runBlocking {
            var unlocks = 0
            val engine =
                PolicyEngine(
                    FakeGuard(locked = true),
                    FakeApprovals(),
                    unlocker = {
                        unlocks++
                        true
                    },
                    ownerGate = { false },
                )
            assertTrue(engine.check(tool()) is Decision.NeedsUser)
            assertEquals(0, unlocks)
        }

    @Test fun `an allowed owner check goes on`() =
        runBlocking {
            val engine = PolicyEngine(FakeGuard(locked = false), FakeApprovals(), ownerGate = { true })
            assertEquals(Decision.Allow, engine.check(tool()))
        }

    @Test fun `task calls are not gated`() =
        runBlocking {
            val engine = PolicyEngine(FakeGuard(locked = false), FakeApprovals(), ownerGate = { false })
            val decision = withContext(TaskCalls.Grant("t1", setOf("screen_tap"))) { engine.check(tool()) }
            assertEquals(Decision.Allow, decision)
        }
}
