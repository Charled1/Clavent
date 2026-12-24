package dev.clavent.mcp

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** ADR-0040: the verification of a result reaches the model in the text footer and in _meta. */
class ToolContentVerificationTest {
    private fun call(result: ToolResult): JsonObject {
        val handler = McpHandler(listOf(Fixed(result)), testPolicy())
        val msg = """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"fixed","arguments":{}}}"""
        return runBlocking { handler.handle(Json.parseToJsonElement(msg)) }!!.jsonObject["result"]!!.jsonObject
    }

    private fun text(r: JsonObject) = r["content"]!!.jsonArray[0].jsonObject["text"]!!.jsonPrimitive.content

    private fun meta(r: JsonObject) = r["_meta"]!!.jsonObject

    @Test
    fun `verification appears in text and meta`() {
        val r = call(ToolResult("ok", Effect.CHANGED, verification = Verification.VERIFIED))
        assertTrue(text(r).endsWith("effect: CHANGED, verification: VERIFIED"))
        assertEquals("VERIFIED", meta(r)["verification"]!!.jsonPrimitive.content)
    }

    @Test
    fun `no verification keeps the old suffix`() {
        val r = call(ToolResult("ok", Effect.CHANGED))
        assertTrue(text(r).endsWith("effect: CHANGED"))
        assertFalse("verification" in meta(r))
    }

    @Test
    fun `unknown is an error`() {
        val r = call(ToolResult("maybe", Effect.UNKNOWN))
        assertTrue(r["isError"]!!.jsonPrimitive.boolean)
        assertEquals("UNKNOWN", meta(r)["effect"]!!.jsonPrimitive.content)
    }

    private class Fixed(private val result: ToolResult) : PhoneTool {
        override val name = "fixed"
        override val description = "test\nPolicy: test."
        override val inputSchema = JsonObject(emptyMap())
        override val risk = Risk.READ
        override val needsUnlock = false
        override val group = "test"

        override suspend fun execute(
            args: JsonObject,
            ctx: ToolContext,
        ) = result
    }
}
