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
        AgentStatus.init { id, _ -> "text $id" }
        val read = AgentStatus.begin(FakeTool("screen_read", "screen"), args)
        val open = AgentStatus.begin(FakeTool("app_open", "app"), args)

        assertEquals(AgentStatus.label("app_open", args), AgentStatus.status.value)
        AgentStatus.end(open)
        assertEquals(AgentStatus.label("screen_read", args), AgentStatus.status.value)
        AgentStatus.end(read)
        assertNull(AgentStatus.status.value)
    }

    @Test
    fun `a call that ends first takes its own label with it, not the newer one's`() {
        AgentStatus.init { id, _ -> "text $id" }
        val wait = AgentStatus.begin(FakeTool("notif_wait", "notif"), args)
        val read = AgentStatus.begin(FakeTool("screen_read", "screen"), args)
        AgentStatus.end(wait)
        assertEquals(AgentStatus.label("screen_read", args), AgentStatus.status.value)
        AgentStatus.end(wait)
        assertEquals(AgentStatus.label("screen_read", args), AgentStatus.status.value)
        AgentStatus.end(read)
        assertNull(AgentStatus.status.value)
    }

    @Test
    fun `screen group tool sets screenActive until it ends`() {
        val read = AgentStatus.begin(FakeTool("screen_read", "screen"), args)

        assertTrue(AgentStatus.screenActive.value)
        AgentStatus.end(read)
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
