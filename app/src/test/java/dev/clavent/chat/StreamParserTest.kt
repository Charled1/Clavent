package dev.clavent.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamParserTest {
    @Test fun `init carries the session id`() {
        assertEquals(
            listOf(StreamEvent.Init("abc")),
            StreamParser.parse("""{"type":"system","subtype":"init","session_id":"abc","tools":[]}"""),
        )
    }

    @Test fun `assistant text and tool use`() {
        val e =
            StreamParser.parse(
                """{"type":"assistant","message":{"content":[{"type":"text","text":"Açıyorum"},""" +
                    """{"type":"tool_use","id":"t1","name":"mcp__phone__app_open","input":{"uri":"https://wa.me/90"}}]}}""",
            )
        assertEquals(StreamEvent.Text("Açıyorum"), e[0])
        assertEquals(StreamEvent.ToolUse("t1", "mcp__phone__app_open", "uri: https://wa.me/90"), e[1])
    }

    @Test fun `tool results from string or block content`() {
        val a = StreamParser.parse("""{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"t1","content":"ok"}]}}""")
        val b =
            StreamParser.parse(
                """{"type":"user","message":{"content":[{"type":"tool_result","tool_use_id":"t2","is_error":true,""" +
                    """"content":[{"type":"text","text":"no"}]}]}}""",
            )
        assertEquals(StreamEvent.ToolResult("t1", "ok", false), a.single())
        assertEquals(StreamEvent.ToolResult("t2", "no", true), b.single())
    }

    @Test fun `result ends the turn`() {
        val done =
            StreamParser.parse(
                """{"type":"result","subtype":"success","is_error":false,"result":"Tamam","session_id":"s","total_cost_usd":0.01}""",
            ).single() as StreamEvent.Done
        assertEquals("Tamam", done.text)
        assertEquals("s", done.sessionId)
        assertTrue(!done.isError)
        assertTrue(
            (StreamParser.parse("""{"type":"result","subtype":"error_max_turns","session_id":"s"}""").single() as StreamEvent.Done).isError,
        )
    }

    @Test fun `garbage lines are ignored`() {
        assertTrue(StreamParser.parse("not json").isEmpty())
        assertTrue(StreamParser.parse("""{"type":"stream_event"}""").isEmpty())
    }

    @Test fun `text deltas stream the reply`() {
        val line =
            """{"type":"stream_event","event":{"type":"content_block_delta","index":0,""" +
                """"delta":{"type":"text_delta","text":"Mer"}},"parent_tool_use_id":null}"""
        assertEquals(listOf(StreamEvent.Delta("Mer")), StreamParser.parse(line))
        // Thinking and tool-input deltas are not reply text.
        assertTrue(
            StreamParser.parse(
                """{"type":"stream_event","event":{"type":"content_block_delta","delta":{"type":"input_json_delta","partial_json":"{"}}}""",
            ).isEmpty(),
        )
        assertTrue(StreamParser.parse("""{"type":"stream_event","event":{"type":"message_start"}}""").isEmpty())
        // A sub-agent's text does not go into the main reply.
        assertTrue(
            StreamParser.parse(
                """{"type":"stream_event","parent_tool_use_id":"t9",""" +
                    """"event":{"type":"content_block_delta","delta":{"type":"text_delta","text":"x"}}}""",
            ).isEmpty(),
        )
    }

    @Test fun `interrupt is a control request`() {
        val msg = Json.parseToJsonElement(StreamParser.interrupt("r1")).jsonObject
        assertEquals("control_request", msg["type"]!!.jsonPrimitive.content)
        assertEquals("interrupt", msg["request"]!!.jsonObject["subtype"]!!.jsonPrimitive.content)
    }

    @Test fun `user message puts images before text`() {
        val msg = Json.parseToJsonElement(StreamParser.userMessage("bu ne?", listOf("image/jpeg" to "AAA"))).jsonObject
        val content = msg["message"]!!.jsonObject["content"]!!.jsonArray
        assertEquals("image", content[0].jsonObject["type"]!!.jsonPrimitive.content)
        assertEquals("bu ne?", content[1].jsonObject["text"]!!.jsonPrimitive.content)
    }

    @Test fun `attachment names are made shell safe`() {
        assertEquals("Fatura_Ekim_2026.pdf", Attachments.sanitize("Fatura Ekim 2026.pdf"))
        assertEquals("rm_-rf.txt", Attachments.sanitize("rm -rf.txt"))
        assertEquals("dosya", Attachments.sanitize("....."))
    }
}
