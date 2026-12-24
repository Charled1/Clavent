package dev.clavent.chat

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditMarksTest {
    @Test
    fun `the edited message carries its old text`() {
        val items = listOf(ChatItem.User("u1", "merhaba"), ChatItem.Assistant("a1", "selam"), ChatItem.User("u2", "yarın 09:00 hatırlat"))
        val out = EditMarks.apply(items, EditMarks.Edit(new = "yarın 09:00 hatırlat", old = "yarın 08:00 hatırlat"))
        assertEquals("yarın 08:00 hatırlat", (out[2] as ChatItem.User).editedFrom)
        assertNull((out[0] as ChatItem.User).editedFrom)
    }

    @Test
    fun `only the first matching message is marked`() {
        val items = listOf(ChatItem.User("u1", "x"), ChatItem.User("u2", "x"))
        val out = EditMarks.apply(items, EditMarks.Edit("x", "eski"))
        assertEquals("eski", (out[0] as ChatItem.User).editedFrom)
        assertNull((out[1] as ChatItem.User).editedFrom)
    }

    @Test
    fun `no edit or no match leaves the chat as it is`() {
        val items = listOf(ChatItem.User("u1", "x"))
        assertEquals(items, EditMarks.apply(items, null))
        assertEquals(items, EditMarks.apply(items, EditMarks.Edit("y", "z")))
    }

    @Test
    fun `an edit round-trips through its stored form`() {
        val e = EditMarks.Edit("yeni\nsatır", "eski | metin")
        assertEquals(e, EditMarks.decode(EditMarks.encode(e)))
        assertNull(EditMarks.decode("bozuk"))
    }
}
