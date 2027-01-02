package dev.clavent.brain

import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentFilesTest {
    private fun msg(
        role: String,
        text: String,
    ) = JsonObject(mapOf("role" to JsonPrimitive(role), "text" to JsonPrimitive(text)))

    private fun pictures(
        n: Int,
        size: Int = 4,
    ) = List(n) { SentPicture("image/jpeg", "$it".padEnd(size, 'A')) }

    private val shelf =
        mapOf(
            "a.jpg" to SentFile("A picture.", pictures(1)),
            "film.mp4" to SentFile("A video.", pictures(12)),
            "uzun.pdf" to SentFile("A PDF.", pictures(12)),
            "not.txt" to SentFile("Its text: süt al"),
        )

    private fun into(
        messages: List<JsonObject>,
        files: SentFiles = SentFiles({ shelf[it] }),
    ) = runBlocking { files.into(JsonArray(messages)) }.map { it as JsonObject }

    private fun JsonObject.seen() = list("parts").count { it.str("type") == "picture" }

    private fun JsonObject.words() = list("parts").filter { it.str("type") == "text" }.joinToString("\n") { it.str("text").orEmpty() }

    @Test fun `several files of one message are opened together, in their order`() {
        val m = into(listOf(msg("user", "bunlara bak\n\n[Ek: /data/x/home/uploads/a.jpg]\n[Ek: /data/x/home/uploads/film.mp4]\n[Ek: /data/x/home/uploads/not.txt]"))).single()
        assertEquals(13, m.seen())
        assertTrue(m.words().startsWith("bunlara bak"))
        assertFalse("the line itself is not for the model", "[Ek:" in m.words())
        assertTrue(m.words().indexOf("a.jpg") < m.words().indexOf("film.mp4") && m.words().indexOf("film.mp4") < m.words().indexOf("süt al"))
    }

    @Test fun `the newest message is shown whole before older ones, and what is missing is said`() {
        val old = msg("user", "[Ek: /x/uploads/uzun.pdf]")
        val new = msg("user", "[Ek: /x/uploads/film.mp4]")
        val (a, _, c) = into(listOf(old, msg("assistant", "gördüm"), new))
        assertEquals(12, c.seen())
        assertEquals(8, a.seen())
        assertTrue("8 of its 12" in a.words())
    }

    @Test fun `only a file that is still here opens, and only the user's own lines count`() {
        val (user, self) = into(listOf(msg("user", "[Ek: /x/uploads/gitti.png]"), msg("assistant", "[Ek: /x/uploads/a.jpg]")))
        assertTrue("not shown here any more" in user.words())
        assertEquals(emptyList<JsonObject>(), self.list("parts"))
    }

    @Test fun `a model that cannot see gets the words, and is asked once more when it says so itself`() {
        var told = 0
        val files = SentFiles({ shelf[it] }, refused = { "does not support images" in it.orEmpty() }) { told++ }
        val m = listOf(msg("user", "[Ek: /x/uploads/a.jpg]"))
        assertFalse(files.blind("overloaded"))
        assertTrue(files.blind("this model does not support images"))
        assertFalse("not a third time", files.blind("this model does not support images"))
        assertEquals(1, told)
        assertEquals(0, into(m, files).single().seen())
        assertTrue("cannot see pictures" in into(m, files).single().words())
    }

    @Test fun `room is shared evenly and small files stay whole`() {
        assertEquals(listOf(1, 10, 9).sum(), SentFiles.share(listOf(1, 12, 12), 20).sum())
        assertEquals(1, SentFiles.share(listOf(12, 1, 12), 20)[1])
        assertEquals(listOf(0, 0), SentFiles.share(listOf(3, 3), 0))
        assertEquals(listOf(0, 5, 11), SentFiles.even((0..11).toList(), 3))
    }

    @Test fun `each service gets pictures in its own form, and plain words stay plain`() {
        val shown = JsonArray(into(listOf(msg("user", "bak [x]\n[Ek: /x/uploads/a.jpg]"))))
        val plain = JsonArray(into(listOf(msg("user", "oku\n[Ek: /x/uploads/not.txt]"))))
        val ask = StepAsk("m", "", emptyList())
        val c = CompletionsWire.body(ask, shown).list("messages").single().list("content")
        assertEquals("data:image/jpeg;base64,0AAA", c.last().obj("image_url")?.str("url"))
        val a = AnthropicWire.body(ask, shown).list("messages").single().list("content")
        assertEquals("0AAA", a.last().obj("source")?.str("data"))
        val r = ResponsesWire.body(ask, shown).list("input").single().list("content")
        assertEquals("data:image/jpeg;base64,0AAA", r.last().str("image_url"))
        assertTrue("a service without pictures takes a string", "süt al" in CompletionsWire.body(ask, plain).list("messages").single().str("content").orEmpty())
        assertTrue("süt al" in ResponsesWire.body(ask, plain).list("input").single().str("content").orEmpty())
    }
}
