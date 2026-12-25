package dev.clavent.chat

import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

/** D.13: a user message knows its engine id, so it can be edited or retried as a branch. */
class UserMessageIdTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun user(
        key: String,
        id: String? = null,
    ) = ChatItem.User(key, "t$key", messageId = id)

    private fun ids(items: List<ChatItem>) = items.filterIsInstance<ChatItem.User>().map { it.messageId }

    @Test fun `id goes to the first user without one`() {
        val items = listOf(user("1", "a"), ChatItem.Assistant("x", "r"), user("2"))
        assertEquals(listOf("a", "b"), ids(assignMessageId(items, "b")))
    }

    @Test fun `ids fill in send order`() {
        var items: List<ChatItem> = listOf(user("1", "a"), user("2"), user("3"))
        items = assignMessageId(items, "b")
        items = assignMessageId(items, "c")
        assertEquals(listOf("a", "b", "c"), ids(items))
    }

    @Test fun `already assigned id is ignored`() {
        val items = listOf(user("1", "a"), user("2"))
        assertEquals(listOf("a", null), ids(assignMessageId(items, "a")))
    }

    @Test fun `no free row leaves items unchanged`() {
        val items = listOf(user("1", "a"))
        assertEquals(items, assignMessageId(items, "b"))
    }

    @Test fun `canBranch needs an id`() {
        assertTrue(canBranch(user("1", "a")))
        assertFalse(canBranch(user("2")))
    }

    @Test fun `history user text carries the id`() {
        val h = DshHistory(File(tmp.root, "log"))
        h.append(
            "s",
            buildJsonObject {
                put("type", "user/message")
                put("seq", 0)
                putJsonObject("data") {
                    put("id", "m1")
                    putJsonObject("source") { put("kind", "user") }
                    put(
                        "content",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put("type", "text")
                                    put("text", "selam")
                                },
                            )
                        },
                    )
                }
            },
        )
        val u = h.transcript("s").filterIsInstance<StreamEvent.UserText>().single()
        assertEquals("selam", u.text)
        assertEquals("m1", u.id)
    }
}
