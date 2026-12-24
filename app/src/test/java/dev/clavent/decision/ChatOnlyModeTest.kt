package dev.clavent.decision

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** D4: the mode sent for a plain-conversation turn (plan 2026-11-27-decision-model Task 5). */
class ChatOnlyModeTest {
    private val mode = chatOnlyMode()
    private val tools = mode["tools"]!!.jsonArray.map { it.jsonPrimitive.content }.toSet()

    @Test
    fun `chat-only mode hides extensions and shell`() {
        assertEquals("chat-only", mode["id"]!!.jsonPrimitive.content)
        assertEquals(setOf("web", "files_read", "subagent"), tools)
        assertEquals(JsonArray(emptyList()), mode["deviceGroups"])
    }

    @Test
    fun `prompt tells the model to ask for tools with only the marker`() {
        val prompt = mode["prompt"]!!.jsonPrimitive.content
        assertTrue(prompt.contains(NEEDS_TOOLS_MARKER))
        assertTrue(prompt.contains("only"))
        assertTrue(prompt.contains("nothing else"))
        assertTrue(startsWithNeedsToolsMarker(" $NEEDS_TOOLS_MARKER"))
        assertTrue(startsWithNeedsToolsMarker("$NEEDS_TOOLS_MARKER\nextra"))
        assertTrue(isNeedsToolsMarker(" $NEEDS_TOOLS_MARKER\n"))
        assertTrue(needsToolsMarkerPrefix("[[needs"))
        assertTrue(needsToolsMarkerPrefix("  [["))
        assertFalse("plain text is no marker", startsWithNeedsToolsMarker("Merhaba"))
        assertFalse("plain text is no prefix", needsToolsMarkerPrefix("Merhaba"))
    }

    @Test
    fun `mode accepted by the engine's validator`() {
        // normalizeMode in engine/packages/plugin-mode/index.js
        assertTrue(mode.keys.all { it in setOf("id", "name", "prompt", "deviceGroups", "tools", "skills") })
        assertTrue(tools.all { it in setOf("shell", "files_read", "files_write", "web", "subagent", "extensions") })
        assertTrue((mode["skills"] as JsonPrimitive).content == "true")
        assertTrue(mode["prompt"]!!.jsonPrimitive.content.length <= 8000)
    }
}
