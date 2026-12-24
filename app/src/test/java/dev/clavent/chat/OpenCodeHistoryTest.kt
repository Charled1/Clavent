package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The OpenCode store maps one message row + one part row to chat events; these shapes come from the
 * engine's opencode.db on the device (schema checked there, see the session log of 2026-11-19).
 * Restored for the legacy archive viewer (A5, ADR-0066).
 */
class OpenCodeHistoryTest {
    private val userMsg = """{"role":"user","time":{"created":1794946052742}}"""
    private val assistantMsg = """{"role":"assistant","time":{"created":1794946096755}}"""

    @Test fun `user text part becomes user text`() {
        val e = OpenCodeHistory.messagePartEvents(userMsg, """{"type":"text","text":"\"oyunu oyna\""}""")
        assertEquals(listOf(StreamEvent.UserText("oyunu oyna")), e)
    }

    @Test fun `an unquoted stored text also maps`() {
        val e = OpenCodeHistory.messagePartEvents(userMsg, """{"type":"text","text":"oyunu oyna"}""")
        assertEquals(listOf(StreamEvent.UserText("oyunu oyna")), e)
    }

    @Test fun `assistant text part becomes reply text`() {
        val e = OpenCodeHistory.messagePartEvents(assistantMsg, """{"type":"text","text":"Tamam, açıyorum."}""")
        assertEquals(listOf(StreamEvent.Text("Tamam, açıyorum.")), e)
    }

    @Test fun `a completed tool part yields its use and result together`() {
        val part =
            """{"type":"tool","tool":"read","callID":"chatcmpl-tool-1",""" +
                """"state":{"status":"complete","input":{"filePath":"/x.md"},"output":"# x"}}"""
        val e = OpenCodeHistory.messagePartEvents(assistantMsg, part)
        assertEquals(2, e.size)
        val use = e[0] as StreamEvent.ToolUse
        assertEquals("chatcmpl-tool-1", use.id)
        assertEquals("read", use.name)
        assertTrue(use.summary.contains("filePath"))
        assertEquals(StreamEvent.ToolResult("chatcmpl-tool-1", "# x", false), e[1])
    }

    @Test fun `a failed tool part yields its use and error`() {
        val part =
            """{"type":"tool","tool":"read","callID":"chatcmpl-tool-2",""" +
                """"state":{"status":"error","input":{"filePath":"/y.md"},"error":"not found"}}"""
        val e = OpenCodeHistory.messagePartEvents(assistantMsg, part)
        assertEquals(StreamEvent.ToolResult("chatcmpl-tool-2", "not found", true), e.last())
    }

    @Test fun `running tools, reasoning and step markers are not chat content`() {
        assertTrue(OpenCodeHistory.messagePartEvents(assistantMsg, """{"type":"step-start"}""").isEmpty())
        assertTrue(
            OpenCodeHistory.messagePartEvents(assistantMsg, """{"type":"reasoning","text":"hmm"}""").isEmpty(),
        )
        val running =
            """{"type":"tool","tool":"read","callID":"c","state":{"status":"running","input":{"filePath":"/z"}}}"""
        assertTrue(OpenCodeHistory.messagePartEvents(assistantMsg, running).isEmpty())
    }

    @Test fun `garbage rows are ignored`() {
        assertTrue(OpenCodeHistory.messagePartEvents("not json", """{"type":"text","text":"x"}""").isEmpty())
        assertTrue(OpenCodeHistory.messagePartEvents(userMsg, "not json").isEmpty())
    }
}
