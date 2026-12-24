package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SourceChipsTest {
    private fun tool(
        key: String,
        name: String,
    ) = ChatItem.Tool(key, name, "", result = "ok")

    @Test
    fun `tool names map to the source the user recognises`() {
        assertEquals(Source.WEB, SourceChips.sourceOf("web_fetch"))
        assertEquals(Source.WEB, SourceChips.sourceOf("mcp__phone__browser_read"))
        assertEquals(Source.SCREEN, SourceChips.sourceOf("phone__screen_read"))
        assertEquals(Source.NOTIFICATIONS, SourceChips.sourceOf("notif_read"))
        assertEquals(Source.MESSAGES, SourceChips.sourceOf("sms_read"))
        assertEquals(Source.CALENDAR, SourceChips.sourceOf("calendar_events"))
        assertEquals(Source.FUTURES, SourceChips.sourceOf("futures_account"))
        assertEquals(Source.BUDGET, SourceChips.sourceOf("budget_status"))
        assertEquals(Source.MEMORY, SourceChips.sourceOf("memory_search"))
        assertNull(SourceChips.sourceOf("task_list"))
    }

    @Test
    fun `the last reply of a turn carries the distinct sources of that turn in first-use order`() {
        val items =
            listOf(
                ChatItem.User("u1", "q"),
                tool("t1", "screen_read"),
                ChatItem.Assistant("a1", "ara"),
                tool("t2", "web_fetch"),
                tool("t3", "screen_tap"),
                ChatItem.Assistant("a2", "son"),
            )
        val map = SourceChips.byReply(items)
        assertEquals(listOf(Source.SCREEN, Source.WEB), map["a2"])
        assertNull(map["a1"])
    }

    @Test
    fun `a reply without tools has no source row`() {
        val items = listOf(ChatItem.User("u1", "q"), ChatItem.Assistant("a1", "selam"), ChatItem.User("u2", "q2"), tool("t", "notif_read"), ChatItem.Assistant("a2", "x"))
        val map = SourceChips.byReply(items)
        assertNull(map["a1"])
        assertEquals(listOf(Source.NOTIFICATIONS), map["a2"])
    }

    @Test
    fun `tools that are not a source give no row`() {
        val items = listOf(ChatItem.User("u1", "q"), tool("t", "task_list"), ChatItem.Assistant("a1", "x"))
        assertTrue(SourceChips.byReply(items).isEmpty())
    }

    @Test
    fun `a turn still running has no row until its reply ends the turn`() {
        val items = listOf(ChatItem.User("u1", "q"), ChatItem.Assistant("a1", "bakıyorum"), tool("t", "web_fetch"))
        assertTrue(SourceChips.byReply(items).isEmpty())
    }
}
