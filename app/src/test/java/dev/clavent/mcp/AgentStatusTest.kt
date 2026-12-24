package dev.clavent.mcp

import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AgentStatusTest {
    private val args = JsonObject(emptyMap())

    @Test
    fun `overlapping tools show top label and restore previous one on end`() {
        AgentStatus.begin(FakeTool("screen_read", "screen"), args)
        AgentStatus.begin(FakeTool("app_open", "app"), args)

        assertEquals(AgentStatus.label("app_open", args), AgentStatus.status.value)
        AgentStatus.end()
        assertEquals(AgentStatus.label("screen_read", args), AgentStatus.status.value)
        AgentStatus.end()
        assertNull(AgentStatus.status.value)
    }

    @Test
    fun `screen group tool sets screenActive until it ends`() {
        AgentStatus.begin(FakeTool("screen_read", "screen"), args)

        assertTrue(AgentStatus.screenActive.value)
        AgentStatus.end()
        assertFalse(AgentStatus.screenActive.value)
    }

    private class FakeTool(
        override val name: String,
        override val group: String,
    ) : PhoneTool {
        override val description = ""
        override val inputSchema = JsonObject(emptyMap())
        override val risk = Risk.READ
        override val needsUnlock = false

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ) = ToolResult("ok", Effect.CHANGED)
    }
}
