package dev.clavent.engine

import dev.clavent.brain.BrainEvent
import dev.clavent.brain.ToolShelf
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class BrainEventsTest {
    private fun json(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    @Test fun `a tool from the far shelf is told by its own name`() {
        val inner = """{"name":"weekly"}"""
        val inWords = json("""{"name":"skill_propose","arguments":"{\"name\":\"weekly\"}"}""")
        val asObject = json("""{"name":"skill_propose","arguments":$inner}""")
        assertEquals("skill_propose" to json(inner), ToolShelf.named("tool_run", inWords))
        assertEquals("skill_propose" to json(inner), ToolShelf.named("tool_run", asObject))
        assertEquals("tool_run" to json("{}"), ToolShelf.named("tool_run", json("{}")))
        assertEquals("notif_read" to json("""{"name":"x"}"""), ToolShelf.named("notif_read", json("""{"name":"x"}""")))
    }

    @Test fun `the chat's line of such a call carries that name and its arguments`() {
        val calls = """{"calls":[{"callId":"c1","tool":"tool_run","arguments":{"name":"skill_propose","arguments":"{\"name\":\"weekly\"}"}}]}"""
        val data = BrainEvents.of(BrainEvent("s", 1, "message/completed", "t", json(calls))).single().getValue("data").jsonObject
        assertEquals("skill_propose", data.getValue("name").jsonPrimitive.content)
        assertEquals("""{"name":"weekly"}""", data.getValue("arguments").jsonPrimitive.content)
    }
}
