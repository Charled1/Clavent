package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/**
 * A5 (ADR-0066): old sessions recorded by the removed engines stay readable. A Claude Code transcript
 * (`.claude/projects/-root/<id>.jsonl` inside the old rootfs home) parses back through [StreamParser]
 * into the events the chat screen renders, and the drawer lists it again.
 */
class LegacyTranscriptTest {
    @get:Rule val tmp = TemporaryFolder()

    private val sessionId = "3f8a2c1e-0000-4000-8000-000000000001"

    private fun legacyHistory(): ChatHistory {
        val home = tmp.newFolder("root")
        val dir = File(home, ".claude/projects/-root").apply { mkdirs() }
        File(dir, "$sessionId.jsonl").writeText(
            listOf(
                """{"type":"user","message":{"role":"user","content":[{"type":"text","text":"oyunu aç"}]}}""",
                """{"type":"assistant","message":{"role":"assistant","content":[""" +
                    """{"type":"text","text":"Açıyorum."},""" +
                    """{"type":"tool_use","id":"t1","name":"mcp__phone__app_open",""" +
                    """"input":{"package":"com.example.game"}}]}}""",
                """{"type":"user","message":{"role":"user","content":[""" +
                    """{"type":"tool_result","tool_use_id":"t1","content":"ok"}]}}""",
            ).joinToString("\n"),
        )
        return ChatHistory(File(tmp.root, "meta.properties"), legacyHome = home)
    }

    @Test fun `legacy transcript fixture yields messages`() {
        val events = legacyHistory().load(sessionId)
        assertEquals(StreamEvent.UserText("oyunu aç"), events[0])
        assertEquals(StreamEvent.Text("Açıyorum."), events[1])
        val use = events[2] as StreamEvent.ToolUse
        assertEquals("t1", use.id)
        assertEquals("mcp__phone__app_open", use.name)
        assertEquals(StreamEvent.ToolResult("t1", "ok", false), events[3])
    }

    @Test fun `legacy session is listed with its first user text as title`() {
        val entries = legacyHistory().list()
        assertTrue(entries.any { it.id == sessionId && it.title == "oyunu aç" })
    }

    @Test fun `missing legacy transcript loads empty`() {
        assertTrue(legacyHistory().load("00000000-0000-4000-8000-000000000000").isEmpty())
    }
}
