package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Perf item 5: chat derivations are memoized by list identity and scroll targets are gated structurally. */
class ChatRenderMemoTest {
    private fun groupTools(items: List<ChatItem>): List<List<ChatItem>> {
        val out = mutableListOf<List<ChatItem>>()
        var run = mutableListOf<ChatItem>()
        items.forEach { item ->
            if (item is ChatItem.Tool) {
                run += item
            } else {
                if (run.isNotEmpty()) {
                    out += run
                    run = mutableListOf()
                }
                out += listOf(item)
            }
        }
        if (run.isNotEmpty()) out += run
        return out
    }

    private val items =
        listOf(
            ChatItem.User("u1", "hello\nsecond line"),
            ChatItem.Tool("t1", "screen_read", "node: a"),
            ChatItem.Tool("t2", "web_search", "query: b"),
            ChatItem.Assistant("a1", "done"),
        )

    @Test fun `same list instance reuses the memoized derivations`() {
        val memo = ChatRenderMemo()
        var computes = 0
        val first =
            memo.get(items) {
                computes++
                chatDerivations(items, ::groupTools)
            }
        val second =
            memo.get(items) {
                computes++
                chatDerivations(items, ::groupTools)
            }
        assertSame(first, second)
        assertEquals(1, computes)
    }

    @Test fun `a new list instance recomputes even with equal content`() {
        val memo = ChatRenderMemo()
        var computes = 0
        val first =
            memo.get(items) {
                computes++
                chatDerivations(items, ::groupTools)
            }
        val copy = items.toList()
        val second =
            memo.get(copy) {
                computes++
                chatDerivations(copy, ::groupTools)
            }
        assertNotSame(first, second)
        assertEquals(2, computes)
    }

    @Test fun `derivations carry groups sources titles and last keys`() {
        val d = chatDerivations(items, ::groupTools)
        assertEquals(listOf(1, 2, 1), d.groups.map { it.size })
        assertEquals(listOf(Source.SCREEN, Source.WEB), d.replySources["a1"])
        assertEquals("hello", d.jobTitles["t1"])
        assertEquals("u1", d.lastUserKey)
        assertEquals("a1", d.lastAssistantKey)
    }

    @Test fun `empty chat derives empty`() {
        val d = chatDerivations(emptyList(), ::groupTools)
        assertTrue(d.groups.isEmpty())
        assertTrue(d.replySources.isEmpty())
        assertTrue(d.jobTitles.isEmpty())
        assertNull(d.lastUserKey)
        assertNull(d.lastAssistantKey)
    }

    @Test fun `job titles come from the preceding user first line`() {
        val groups =
            listOf(
                listOf(ChatItem.Tool("t0", "screen_read", "")),
                listOf(ChatItem.User("u", "[Bağlam: ctx]\nMerhaba dünya\nikinci")),
                listOf(ChatItem.Tool("t1", "screen_read", ""), ChatItem.Tool("t2", "sms_read", "")),
            )
        val titles = jobTitlesOf(groups) { withoutContext(it).lineSequence().firstOrNull().orEmpty().take(60) }
        assertEquals("", titles["t0"])
        assertEquals("Merhaba dünya", titles["t1"])
        assertEquals(null, titles["u"])
    }

    @Test fun `content types distinguish runs and singles`() {
        assertEquals("tools", chatContentType(listOf(ChatItem.Tool("t1", "x", ""), ChatItem.Tool("t2", "y", ""))))
        assertEquals("tool", chatContentType(listOf(ChatItem.Tool("t1", "x", ""))))
        assertEquals("user", chatContentType(listOf(ChatItem.User("u", "hi"))))
        assertEquals("assistant", chatContentType(listOf(ChatItem.Assistant("a", "hi"))))
        assertEquals("notice", chatContentType(listOf(ChatItem.Notice("n", "hi"))))
        assertEquals("reasoning", chatContentType(listOf(ChatItem.Reasoning("r", "hi"))))
        assertEquals("empty", chatContentType(emptyList()))
    }

    @Test fun `auto scroll target follows group count and thinking`() {
        assertEquals(-1, autoScrollTarget(0, thinking = false))
        assertEquals(0, autoScrollTarget(0, thinking = true))
        assertEquals(0, autoScrollTarget(1, thinking = false))
        assertEquals(2, autoScrollTarget(3, thinking = false))
        assertEquals(3, autoScrollTarget(3, thinking = true))
    }
}
