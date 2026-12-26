package dev.clavent.ui.memory

import dev.clavent.memory.LearningMemoryAuto
import dev.clavent.memory.MemoryKind
import dev.clavent.memory.UserMemory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class AboutYouTest {
    private val tr = Locale.forLanguageTag("tr")
    private val now = 1_000L * LearningMemoryAuto.STALE_AFTER_MS

    private fun memory(
        id: String,
        kind: MemoryKind = MemoryKind.FACT,
        at: Long = now,
        expires: Long = 0,
    ) = UserMemory(id, kind, id, at, at, expiresAt = expires)

    @Test fun `what is so and how it is wanted are told apart, in the order they came`() {
        val you = aboutYou(listOf(memory("a"), memory("b", MemoryKind.PREFERENCE), memory("c")), now)
        assertEquals(listOf("a", "c"), you.facts.map { it.id })
        assertEquals(listOf("b"), you.wishes.map { it.id })
        assertEquals(emptySet<String>(), you.fading)
    }

    @Test fun `what ended or was of no use for ninety days is marked`() {
        val you =
            aboutYou(
                listOf(
                    memory("fresh", expires = now + 1),
                    memory("ended", expires = now),
                    memory("old", at = now - LearningMemoryAuto.STALE_AFTER_MS - 1),
                ),
                now,
            )
        assertEquals(setOf("ended", "old"), you.fading)
    }

    @Test fun `what the work needs stands apart from the user`() {
        assertTrue(isWorkNote("Fiyat serisi POST https://example.com/api/funds ile çekilir; gövde {fonKodu, dil}"))
        assertTrue(isWorkNote("Hazır betik /sdcard/Download/bot/seri.mjs"))
        assertTrue(isWorkNote("task_done erken işaretlendi, todo_write kullanılmadı: {}"))
        assertFalse(isWorkNote("Sitesi https://example.com"))
        assertFalse(isWorkNote("Kira ayın 5'inde; 14.500 TL"))
    }

    @Test fun `a record reads as one sentence`() {
        assertEquals("İstanbul'da oturuyor.", asSentence(" istanbul'da  oturuyor ", tr))
        assertEquals("Çay içer!", asSentence("çay içer!", tr))
        assertEquals("Der ki: \"Kısa yaz.\"", asSentence("der ki: \"Kısa yaz.\"", tr))
        assertEquals("", asSentence("  ", tr))
    }

    @Test fun `it speaks of you without calling you the user`() {
        assertEquals("İstanbul'da oturuyor.", asSentence("Kullanıcı istanbul'da oturuyor", tr))
        assertEquals("Kızının doğum günü 3 Mayıs.", asSentence("Kullanıcının kızının doğum günü 3 Mayıs", tr))
        assertEquals("Prefers tea.", asSentence("The user prefers tea", Locale.ENGLISH))
        assertEquals("Name is Deniz.", asSentence("User's name is Deniz", Locale.ENGLISH))
        listOf("Kullanıcı adı deniz42.", "Kullanıcı arayüzü koyu.", "Kullanıcıya siz de.", "Username is deniz42.", "User interface is dark.", "Kullanıcı.").forEach {
            assertEquals(it, asSentence(it, tr))
        }
    }

    @Test fun `a wish is known by its words`() {
        assertEquals(MemoryKind.PREFERENCE, kindOf("Cevapları kısa seviyorum", tr))
        assertEquals(MemoryKind.PREFERENCE, kindOf("Bana Deniz de", tr))
        assertEquals(MemoryKind.PREFERENCE, kindOf("I prefer tea", Locale.ENGLISH))
        assertEquals(MemoryKind.FACT, kindOf("Kira ayın 5'inde", tr))
        assertEquals("a word inside another is not one", MemoryKind.FACT, kindOf("Listem dolapta", tr))
        assertEquals(MemoryKind.FACT, kindOf("İstanbul'da oturuyorum", tr))
    }
}
