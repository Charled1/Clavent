package dev.clavent.mcp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Final review I2: a task process presents its own token, so phone-mcp knows the call is unattended. */
class McpAuthTest {
    @Test
    fun taskTokenMarksTheCallerUnattended() {
        assertEquals(McpAuth.Caller.CHAT, McpAuth.caller("Bearer chat", "chat", "task"))
        assertEquals(McpAuth.Caller.TASK, McpAuth.caller("Bearer task", "chat", "task"))
        assertNull(McpAuth.caller("Bearer other", "chat", "task"))
        assertNull(McpAuth.caller(null, "chat", "task"))
        assertNull(McpAuth.caller("Bearer ", "chat", ""))
    }
}
