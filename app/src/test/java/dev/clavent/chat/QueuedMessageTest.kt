package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Test

/** Gece tasarımı A: a message sent during a run waits ("Sırada") until the engine takes it at the next step. */
class QueuedMessageTest {
    private fun user(
        key: String,
        id: String? = null,
        queued: Boolean = false,
    ) = ChatItem.User(key, "t$key", messageId = id, queued = queued)

    private fun queued(items: List<ChatItem>) = items.filterIsInstance<ChatItem.User>().map { it.queued }

    @Test fun `the taken message stops waiting, others keep waiting`() {
        val items = listOf(user("1", "a"), user("2", "b", queued = true), user("3", "c", queued = true))
        assertEquals(listOf(false, false, true), queued(markDelivered(items, "b")))
    }

    @Test fun `an unknown id changes nothing`() {
        val items = listOf(user("1", "a", queued = true))
        assertEquals(items, markDelivered(items, "zzz"))
    }

    @Test fun `the end of a turn or a stop clears every wait`() {
        val items = listOf(user("1", "a", queued = true), ChatItem.Assistant("x", "r"), user("2", queued = true))
        assertEquals(listOf(false, false), queued(clearQueued(items)))
    }

    @Test fun `an undone message leaves the chat`() {
        val items = listOf(user("1", "a"), user("2", "b", queued = true))
        assertEquals(listOf("1"), removeUser(items, "2").map { it.key })
    }
}
