package dev.clavent.chat

import dev.clavent.sourceText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Inline report 2026-12-10 (item 1): mid-turn assistant texts ("still working…") rendered
 * exactly like the final reply, so the turn looked finished and cut off. Replies that a tool
 * step follows are interim status text; only a turn's last reply is the answer.
 */
class ChatInterimTest {
    private fun user(k: String) = ChatItem.User(k, "q")

    private fun assistant(k: String) = ChatItem.Assistant(k, "t$k")

    private fun tool(k: String) = ChatItem.Tool(k, "screen_read", "s")

    @Test fun `a following step marks the current turn's replies interim`() {
        val items = listOf(user("u1"), assistant("a0"), tool("t0"), assistant("a1"))
        val marked = markRepliesInterim(items)
        assertTrue((marked[1] as ChatItem.Assistant).interim)
        assertTrue((marked[3] as ChatItem.Assistant).interim)
    }

    @Test fun `marking stops at the current turn`() {
        val marked = markRepliesInterim(listOf(assistant("a0"), user("u1"), assistant("a1")))
        assertFalse((marked[0] as ChatItem.Assistant).interim)
        assertTrue((marked[2] as ChatItem.Assistant).interim)
    }

    @Test fun `at turn end every reply but the last of its turn is interim`() {
        val items = listOf(user("u1"), assistant("a1"), tool("t1"), assistant("a2"), user("u2"), assistant("a3"))
        val marked = markInterimReplies(items)
        assertTrue((marked[1] as ChatItem.Assistant).interim)
        assertFalse((marked[3] as ChatItem.Assistant).interim)
        assertFalse((marked[5] as ChatItem.Assistant).interim)
    }

    @Test fun `markInterimReplies never unmarks`() {
        val items =
            listOf(
                user("u1"),
                assistant("a1").copy(interim = true),
                assistant("a2").copy(interim = true),
            )
        val marked = markInterimReplies(items)
        assertTrue((marked[1] as ChatItem.Assistant).interim)
        assertTrue((marked[2] as ChatItem.Assistant).interim)
        assertEquals(items.map { it.key }, marked.map { it.key })
    }

    @Test fun `session marks replies interim when a step follows and the screen renders them as status`() {
        val session = sourceText("src/main/java/dev/clavent/chat/ChatSession.kt")
        assertTrue(session.contains("markRepliesInterim"))
        assertTrue(session.contains("markInterimReplies"))
        val screen = sourceText("src/main/java/dev/clavent/ui/ChatScreen.kt")
        assertTrue(screen.contains("item.interim"))
        assertTrue(screen.contains("InterimRow"))
    }
}
