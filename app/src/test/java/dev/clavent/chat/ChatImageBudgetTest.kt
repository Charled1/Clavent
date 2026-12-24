package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatImageBudgetTest {
    private fun tool(
        key: String,
        imageChars: Int,
    ) = ChatItem.Tool(key, "shot", "", result = "ok", image = "image/png" to "x".repeat(imageChars))

    private fun assistant(
        key: String,
        imageChars: Int,
    ) = ChatItem.Assistant(key, "reply", image = "image/png" to "y".repeat(imageChars))

    @Test
    fun oldestImagesAreEvictedFirstWhenOverBudget() {
        val items = listOf(tool("t1", 600), assistant("a1", 600), tool("t2", 600))

        val kept = evictImagesOverBudget(items, budgetChars = 1_200)

        assertNull((kept[0] as ChatItem.Tool).image)
        assertEquals("ok", (kept[0] as ChatItem.Tool).result)
        assertNotNull((kept[1] as ChatItem.Assistant).image)
        assertNotNull((kept[2] as ChatItem.Tool).image)
    }

    @Test
    fun underBudgetReturnsTheSameList() {
        val items = listOf(tool("t1", 10), assistant("a1", 20))
        assertSame(items, evictImagesOverBudget(items, budgetChars = 1_200))
    }

    @Test
    fun newestImageIsKeptEvenWhenItAloneExceedsBudget() {
        val items = listOf(tool("t1", 600), tool("t2", 600))

        val kept = evictImagesOverBudget(items, budgetChars = 100)

        assertNull((kept[0] as ChatItem.Tool).image)
        assertNotNull((kept[1] as ChatItem.Tool).image)
        assertTrue((kept[1] as ChatItem.Tool).image!!.second.length == 600)
    }

    @Test
    fun itemsWithoutImagesAreUntouched() {
        val items = listOf(ChatItem.Tool("t1", "shot", "", result = "ok"), ChatItem.Notice("n1", "hi"))
        assertSame(items, evictImagesOverBudget(items, budgetChars = 1))
    }
}
