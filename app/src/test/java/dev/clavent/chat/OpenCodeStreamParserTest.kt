package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OpenCodeStreamParserTest {
    @Test fun `step_start carries the session id`() {
        val line =
            """{"type":"step_start","timestamp":1794946104809,"sessionID":"ses_e14e0266bffe9kCbOZN1ypBLU0",""" +
                """"part":{"id":"prt_...","messageID":"msg_...","sessionID":"ses_...","type":"step-start"}}"""
        assertEquals(listOf(StreamEvent.Init("ses_e14e0266bffe9kCbOZN1ypBLU0")), OpenCodeStreamParser.parse(line))
    }

    @Test fun `text event yields the full text`() {
        val line =
            """{"type":"text","timestamp":1794946105099,"sessionID":"ses_...",""" +
                """"part":{"id":"prt_...","type":"text","text":"Merhaba, ben ...","time":{"start":1,"end":2}}}"""
        assertEquals(listOf(StreamEvent.Text("Merhaba, ben ...")), OpenCodeStreamParser.parse(line))
    }

    @Test fun `running tool use is summarized from camelCase filePath`() {
        val line =
            """{"type":"tool_use","timestamp":1794946106400,"sessionID":"ses_...",""" +
                """"part":{"type":"tool","tool":"read","callID":"chatcmpl-tool-940fed11fdcc2b5c",""" +
                """"state":{"status":"running","input":{"filePath":"/x.md"},"id":"prt_...","sessionID":"ses_...","messageID":"msg_..."}}}"""
        val use = OpenCodeStreamParser.parse(line).single() as StreamEvent.ToolUse
        assertEquals("chatcmpl-tool-940fed11fdcc2b5c", use.id)
        assertEquals("read", use.name)
        // summarize() prefers "file_path", not "filePath", so the first key wins verbatim.
        assertTrue(use.summary.contains("filePath: /x.md"))
    }

    @Test fun `complete tool use carries the output`() {
        val line =
            """{"type":"tool_use","timestamp":1794946106600,"sessionID":"ses_...",""" +
                """"part":{"type":"tool","tool":"bash","callID":"chatcmpl-tool-abc",""" +
                """"state":{"status":"complete","input":{"command":"ls"},"output":"file1\nfile2",""" +
                """"time":{"start":1,"end":2},"id":"prt_...","sessionID":"ses_...","messageID":"msg_..."}}}"""
        assertEquals(
            listOf(StreamEvent.ToolResult("chatcmpl-tool-abc", "file1\nfile2", false)),
            OpenCodeStreamParser.parse(line),
        )
    }

    @Test fun `error tool use carries the error text`() {
        val line =
            """{"type":"tool_use","timestamp":1794946106459,"sessionID":"ses_...",""" +
                """"part":{"type":"tool","tool":"read","callID":"chatcmpl-tool-86d57443540c6555",""" +
                """"state":{"status":"error","input":{"filePath":"/y.md"},""" +
                """"error":"The user rejected permission to use this specific tool call.",""" +
                """"time":{"start":1,"end":2},"id":"prt_...","sessionID":"ses_...","messageID":"msg_..."}}}"""
        val result = OpenCodeStreamParser.parse(line).single() as StreamEvent.ToolResult
        assertEquals("chatcmpl-tool-86d57443540c6555", result.toolUseId)
        assertEquals("The user rejected permission to use this specific tool call.", result.text)
        assertTrue(result.isError)
    }

    @Test fun `stop step finishes the turn with cost`() {
        val line =
            """{"type":"step_finish","timestamp":1794946105100,"sessionID":"ses_...",""" +
                """"part":{"id":"prt_...","reason":"stop","messageID":"msg_...","type":"step-finish",""" +
                """"tokens":{"total":16041,"input":15958,"output":42,"reasoning":41,""" +
                """"cache":{"write":0,"read":0}},"cost":0}}"""
        assertEquals(
            StreamEvent.Done("ses_...", false, null, 0.0, emptyList(), 16041),
            OpenCodeStreamParser.parse(line).single(),
        )
    }

    @Test fun `tool-calls step keeps the turn going`() {
        val line =
            """{"type":"step_finish","timestamp":1794946106700,"sessionID":"ses_...",""" +
                """"part":{"id":"prt_...","reason":"tool-calls","tokens":{"total":100},"cost":0,"type":"step-finish"}}"""
        assertTrue(OpenCodeStreamParser.parse(line).isEmpty())
    }

    @Test fun `garbage lines are ignored`() {
        assertTrue(OpenCodeStreamParser.parse("not json").isEmpty())
    }
}
