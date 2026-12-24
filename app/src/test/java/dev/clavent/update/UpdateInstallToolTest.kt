package dev.clavent.update

import dev.clavent.mcp.Effect
import dev.clavent.mcp.FakeApprovals
import dev.clavent.mcp.FakeGuard
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.policy.Decision
import dev.clavent.policy.PolicyEngine
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0077 §4: the install confirm is a WRITE tool behind PolicyEngine, and it never installs by itself. */
class UpdateInstallToolTest {
    private val ctx =
        object : ToolContext {
            override suspend fun requestApproval(
                title: String,
                detail: String,
            ): Boolean = false
        }

    @Test fun `the tool is a write action that executes nothing`() {
        val tool = UpdateInstallTool("v1.2.0")
        assertEquals("app_update_install", tool.name)
        assertEquals(Risk.WRITE, tool.risk)
        val result = runBlocking { tool.execute(JsonObject(emptyMap()), ctx) }
        assertEquals(Effect.NEEDS_USER, result.effect)
    }

    @Test fun `policy engine denies when the user refuses`() {
        val engine = PolicyEngine(FakeGuard(), FakeApprovals(answer = false))
        val decision = runBlocking { engine.check(UpdateInstallTool("v1.2.0")) }
        assertTrue(decision is Decision.NeedsUser)
    }

    @Test fun `policy engine allows only after the user confirms`() {
        val approvals = FakeApprovals(answer = true)
        val engine = PolicyEngine(FakeGuard(), approvals)
        val decision = runBlocking { engine.check(UpdateInstallTool("v1.2.0")) }
        assertEquals(Decision.Allow, decision)
        assertTrue(approvals.asked.single().startsWith("app_update_install:"))
    }
}
