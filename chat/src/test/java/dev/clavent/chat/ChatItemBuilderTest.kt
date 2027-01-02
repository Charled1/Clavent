package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Perf item 6: the older-page builder mirrors loadTranscript's event-to-item mapping. */
class ChatItemBuilderTest {
    private var seq = 0

    private fun build(events: List<StreamEvent>): List<ChatItem> = buildChatItems(events) { "k${seq++}" }

    @Test fun `user and assistant text become rows`() {
        val items =
            build(
                listOf(
                    StreamEvent.UserText("merhaba", "m1"),
                    StreamEvent.Text("selam"),
                ),
            )
        assertEquals(2, items.size)
        assertEquals("m1", (items[0] as ChatItem.User).messageId)
        assertEquals("merhaba", (items[0] as ChatItem.User).text)
        assertEquals("selam", (items[1] as ChatItem.Assistant).text)
    }

    @Test fun `tool result merges onto its tool use`() {
        val items =
            build(
                listOf(
                    StreamEvent.ToolUse("call_1", "mcp__phone__screen_read", "node: a"),
                    StreamEvent.ToolResult("call_1", "found it", isError = false),
                ),
            )
        val tool = items.single() as ChatItem.Tool
        assertEquals("screen_read", tool.name)
        assertEquals("found it", tool.result)
        assertTrue(tool.done)
    }

    @Test fun `orphan tool result is dropped`() {
        val items = build(listOf(StreamEvent.ToolResult("nope", "lost", isError = true)))
        assertTrue(items.isEmpty())
    }

    @Test fun `secrets are redacted from built rows`() {
        val items =
            build(
                listOf(
                    StreamEvent.ToolUse("c1", "bash", "command: x"),
                    StreamEvent.ToolResult("c1", "password: hunter2", isError = false),
                ),
            )
        val tool = items.single() as ChatItem.Tool
        assertTrue(tool.result.orEmpty().contains("[redacted:password]"))
    }

    @Test fun `running job is parked as unknown`() {
        val info =
            JobInfo(
                id = "j1",
                kind = "bash",
                label = "job",
                startedAt = 1,
                status = JobInfo.RUNNING,
                finishedAt = null,
                detail = null,
            )
        val items = build(listOf(StreamEvent.Job(info)))
        assertEquals(JobInfo.UNKNOWN, (items.single() as ChatItem.Job).info.status)
    }

    @Test fun `plan mode and done produce no rows`() {
        val items =
            build(
                listOf(
                    StreamEvent.PlanMode(true),
                    StreamEvent.Done("s", isError = false, text = "ignored", costUsd = null),
                ),
            )
        assertTrue(items.isEmpty())
        assertNull(items.firstOrNull())
    }

    @Test fun `a message that moved to another model shows once`() {
        var n = 0
        val built = buildChatItems(listOf(StreamEvent.UserText("selam", "a"), StreamEvent.UserText("selam", "b"), StreamEvent.Text("Merhaba"), StreamEvent.UserText("selam", "c"))) { "k${n++}" }
        assertEquals(listOf("b", null, "c"), built.map { (it as? ChatItem.User)?.messageId })
    }
}
