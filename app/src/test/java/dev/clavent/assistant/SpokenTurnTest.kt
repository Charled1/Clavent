package dev.clavent.assistant

import dev.clavent.chat.ChatItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Voice dialogue 2026-12-17: the reply is spoken sentence by sentence while the model is still writing it. */
class SpokenTurnTest {
    private val user = ChatItem.User("u", "soru")

    private fun said(
        text: String,
        key: String = "a",
    ) = ChatItem.Assistant(key, text)

    private fun SpokenTurn.feed(
        text: String,
        level: Narration = Narration.RESULT,
        finished: Boolean = false,
    ) = next(listOf(user, said(text)), "u", level, finished)

    @Test fun `a streaming reply is spoken as soon as it is clearly a reply, never twice`() {
        val t = SpokenTurn()
        assertEquals(emptyList<String>(), t.feed("Yarın hava güneşli. Sıcak"))
        assertEquals(listOf("Yarın hava güneşli.", "Sıcaklık yirmi derece."), t.feed("Yarın hava güneşli. Sıcaklık yirmi derece. Şem"))
        assertEquals(emptyList<String>(), t.feed("Yarın hava güneşli. Sıcaklık yirmi derece. Şemsiye"))
        assertEquals(listOf("Şemsiye gerekmez."), t.feed("Yarın hava güneşli. Sıcaklık yirmi derece. Şemsiye gerekmez.", finished = true))
        assertEquals(emptyList<String>(), t.feed("Yarın hava güneşli. Sıcaklık yirmi derece. Şemsiye gerekmez.", finished = true))
    }

    @Test fun `start before the second sentence ends and keep the rest exactly once`() {
        val t = SpokenTurn()
        val first = "Bugün hava açık."
        val second = "Yarın ise öğleden sonra yağış bekleniyor."
        assertTrue(t.feed("$first Yarın is").isEmpty())
        assertEquals(listOf(first), t.feed("$first Yarın ise öğ"))
        assertTrue(t.feed("$first Yarın ise öğleden sonra").isEmpty())
        assertEquals(listOf(second), t.feed("$first $second", finished = true))
    }

    @Test fun `a code block does not count as a second sentence`() {
        assertTrue(SpokenTurn().feed("Kontrol ediyorum. ```val x = 1").isEmpty())
    }

    @Test fun `with every line narrated the first sentence does not wait for a second one`() {
        assertEquals(listOf("Bakıyorum."), SpokenTurn().feed("Bakıyorum. Bir", Narration.EVERY))
    }

    @Test fun `a short status line stays quiet when only results are read`() {
        val t = SpokenTurn()
        val items = listOf(user, said("Takvimine bakıyorum.", "s"), ChatItem.Tool("t", "calendar", ""))
        assertEquals(emptyList<String>(), t.next(items.take(2), "u", Narration.RESULT, false))
        assertEquals(emptyList<String>(), t.next(items, "u", Narration.RESULT, false))
        assertEquals(listOf("Yarın boşsun."), t.next(items + said("Yarın boşsun.", "r"), "u", Narration.RESULT, true))
    }

    @Test fun `result lines are read at the short level, without the mark`() {
        val items = listOf(user, said("✓ Mesaj gitti", "s"), ChatItem.Tool("t", "x", ""))
        assertEquals(listOf("Mesaj gitti"), SpokenTurn().next(items, "u", Narration.SHORT, false))
    }

    @Test fun `numbers, abbreviations and unfinished code do not split or leak`() {
        val t = SpokenTurn()
        assertEquals(
            listOf("Dr. Ayşe 15. günde arayacak."),
            t.feed("Dr. Ayşe 15. günde arayacak. Kod ```val a = 1. val b", Narration.EVERY),
        )
        assertEquals(listOf("Kod bu kadar."), t.feed("Dr. Ayşe 15. günde arayacak. Kod ```val a = 1. val b``` bu kadar.", Narration.EVERY, true))
    }

    @Test fun `one reply is never read past the speech cap`() {
        val long = "Bu cümle otuz harf civarında. ".repeat(200)
        assertTrue(SpokenTurn().feed(long, finished = true).sumOf { it.length } <= SpokenTurn.MAX_CHARS + 40)
    }

    @Test fun `a turn that ended with an error has something to say`() {
        val failed = listOf(user, ChatItem.Notice("n", "Bağlantı yok", isError = true))
        assertEquals("Bağlantı yok", VoiceNarration.failure(failed, "u"))
        assertNull(VoiceNarration.failure(failed + said("Oldu."), "u"))
        assertNull(VoiceNarration.failure(listOf(user, ChatItem.Notice("n", "bilgi")), "u"))
    }

    @Test fun `waiting sentences are joined into one breath up to the limit`() {
        val q = SpeechQueue()
        q.add(listOf("Bir.", "İki.", "x".repeat(SpeechQueue.BREATH_CHARS)))
        assertEquals("Bir. İki.", q.next())
        assertEquals("x".repeat(SpeechQueue.BREATH_CHARS), q.next())
        assertNull(q.next())
    }

    @Test fun `a false interruption resumes with the sentence that was cut`() {
        val q = SpeechQueue()
        q.add(listOf("x".repeat(SpeechQueue.BREATH_CHARS), "Son."))
        val cut = q.next()
        q.interrupt()
        assertTrue(q.interrupted)
        assertNull(q.next())
        q.resume()
        assertFalse(q.interrupted)
        assertEquals(cut, q.next())
        assertEquals("Son.", q.next())
    }

    @Test fun `a real interruption forgets the rest`() {
        val q = SpeechQueue()
        q.add(listOf("Bir."))
        q.next()
        q.interrupt()
        q.clear()
        assertFalse(q.interrupted)
        assertNull(q.next())
    }
}
