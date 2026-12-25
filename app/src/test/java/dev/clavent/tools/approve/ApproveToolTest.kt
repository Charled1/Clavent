package dev.clavent.tools.approve

import dev.clavent.mcp.McpHandler
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.testPolicy
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Test

class ApproveToolTest {
    private class Ctx(val answer: Boolean) : ToolContext {
        val asked = mutableListOf<String>()

        override suspend fun requestApproval(
            title: String,
            detail: String,
        ): Boolean {
            asked += detail
            return answer
        }
    }

    private fun run(
        json: String,
        ctx: Ctx,
    ): String =
        runBlocking {
            val out = ApproveTool { _, _ -> "" }.execute(Json.parseToJsonElement(json).jsonObject, ctx).text
            Json.parseToJsonElement(out).jsonObject["behavior"]!!.jsonPrimitive.content
        }

    @Test fun `phone tools and read-only built-ins pass without asking`() {
        val ctx = Ctx(answer = false)
        assertEquals("allow", run("""{"tool_name":"mcp__phone__screen_tap","input":{"node":"e1"}}""", ctx))
        assertEquals("allow", run("""{"tool_name":"Read","input":{"file_path":"/root/a"}}""", ctx))
        assertEquals(0, ctx.asked.size)
    }

    /** Regression: an "effect:" footer made Claude Code reject the result ("invalid permission result"). */
    @Test fun `result reaches Claude Code as bare JSON`() {
        val handler = McpHandler(listOf(ApproveTool { _, _ -> "" }), testPolicy())
        val res =
            runBlocking {
                handler.handle(
                    Json.parseToJsonElement(
                        """{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":"approve",""" +
                            """"arguments":{"tool_name":"mcp__phone__app_open","input":{"package":"x"}}}}""",
                    ),
                )
            }!!.jsonObject["result"]!!.jsonObject["content"]!!.let {
                it as JsonArray
            }[0].jsonObject["text"]!!.jsonPrimitive.content
        val parsed = Json.parseToJsonElement(res).jsonObject
        assertEquals("allow", parsed["behavior"]!!.jsonPrimitive.content)
        assertEquals("x", parsed["updatedInput"]!!.jsonObject["package"]!!.jsonPrimitive.content)
    }

    @Test fun `bash is asked on the phone with the command shown`() {
        val no = Ctx(answer = false)
        assertEquals("deny", run("""{"tool_name":"Bash","input":{"command":"ls ~"}}""", no))
        assertEquals(listOf("ls ~"), no.asked)
        assertEquals("allow", run("""{"tool_name":"Bash","input":{"command":"ls ~"}}""", Ctx(answer = true)))
    }
}
