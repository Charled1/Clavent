package dev.clavent.assistant

import dev.clavent.chat.ChatItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Spec 2026-12-06, round 3: status lines are always written; the level picks which are spoken. */
class VoiceNarrationTest {
    private val items =
        listOf(
            ChatItem.User("u0", "eski"),
            ChatItem.Assistant("a0", "eski yanıt"),
            ChatItem.User("u1", "Ahmet'e yaz"),
            ChatItem.Assistant("a1", "WhatsApp açıldı, Ahmet sohbeti bulundu"),
            ChatItem.Tool("t1", "screen_tap", "x"),
            ChatItem.Assistant("a2", "✓ Mesaj gönderildi"),
            ChatItem.Assistant("a3", "Ahmet yanıt verdi, iş bitti."),
        )

    @Test fun `statuses are this turn's interim lines, the result mark is dropped`() {
        val s = VoiceNarration.statuses(items, "u1", finished = false)
        assertEquals(listOf("WhatsApp açıldı, Ahmet sohbeti bulundu", "Mesaj gönderildi", "Ahmet yanıt verdi, iş bitti."), s.map { it.text })
        assertEquals(listOf(false, true, false), s.map { it.result })
    }

    @Test fun `once the turn ends the last line is the reply, not a status`() {
        assertEquals(2, VoiceNarration.statuses(items, "u1", finished = true).size)
        assertEquals("Ahmet yanıt verdi, iş bitti.", VoiceNarration.reply(items, "u1"))
        assertNull(VoiceNarration.reply(items.take(3), "u1"))
    }

    @Test fun `every step speaks all, short summary only results, result only none`() {
        val plain = Status("a", "x", result = false)
        val done = Status("b", "y", result = true)
        assertTrue(VoiceNarration.speaks(Narration.EVERY, plain))
        assertFalse(VoiceNarration.speaks(Narration.SHORT, plain))
        assertTrue(VoiceNarration.speaks(Narration.SHORT, done))
        assertFalse(VoiceNarration.speaks(Narration.RESULT, done))
    }

    @Test fun `a lone stop word stops, a sentence with it does not`() {
        assertTrue(VoiceNarration.isStop("Dur."))
        assertTrue(VoiceNarration.isStop(" durdur "))
        assertTrue(VoiceNarration.isStop("İptal"))
        assertFalse(VoiceNarration.isStop("durum ne"))
        assertFalse(VoiceNarration.isStop("dur ve bekle sonra yaz"))
    }

    @Test fun `the voice prefix keeps the user's words and asks for marked status lines`() {
        val p = VoiceNarration.prefix("Ahmet'e yaz")
        assertTrue(p.contains("Ahmet'e yaz"))
        assertTrue(p.contains(VoiceNarration.RESULT_MARK.trim()))
    }

    @Test fun `live use tells the model what else was heard and hides it from the bubble`() {
        val p = VoiceNarration.livePrefix("Ayran ekle", listOf("Bayram ekle"))
        assertTrue("\"Bayram ekle\"" in p && "screen_do" in p)
        assertEquals("Ayran ekle", dev.clavent.chat.withoutContext(p))
        assertFalse("may also" in VoiceNarration.livePrefix("Ayran ekle"))
    }

    @Test fun `the chat bubble shows only the user's words, not the voice instruction`() {
        assertEquals("Ahmet'e yaz", dev.clavent.chat.withoutContext(VoiceNarration.prefix("Ahmet'e yaz")))
    }

    @Test fun `settings keep the level and the screen switch`() {
        val s = java.io.File("../settings/src/main/java/dev/clavent/settings/AppSettings.kt").readText()
        assertTrue(s.contains("val narration: StateFlow<dev.clavent.assistant.Narration>"))
        assertTrue(s.contains("val voiceShowScreen: StateFlow<Boolean>"))
        val page = java.io.File("src/main/java/dev/clavent/ui/settings/ConversationPage.kt").readText()
        assertTrue(page.contains("R.string.voice_narration_title"))
        assertTrue(page.contains("R.string.voice_show_screen"))
    }
}
