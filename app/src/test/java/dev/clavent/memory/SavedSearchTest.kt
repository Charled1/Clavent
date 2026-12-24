package dev.clavent.memory

import dev.clavent.checklist.Checklist
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/** D.15: one search over memory, lists, screen memory and summaries. */
class SavedSearchTest {
    private val day = 86_400_000L

    private fun mem(
        id: String,
        text: String,
        at: Long,
    ) = UserMemory(id, MemoryKind.FACT, text, at, at)

    private fun list(
        id: String,
        title: String,
        content: String,
        at: Long,
    ) = Checklist(id, title, content, emptyList(), at)

    @Test
    fun `turkish letters match loosely and every word is needed`() {
        assertTrue(SavedSearch.matches("kadikoy moda", "Ahmet: Moda Cd. 12, Kadıköy"))
        assertFalse(SavedSearch.matches("kadikoy besiktas", "Ahmet: Moda Cd. 12, Kadıköy"))
    }

    @Test
    fun `words match at their start only`() {
        assertTrue(SavedSearch.matches("kad", "Kadıköy"))
        assertFalse(SavedSearch.matches("koy", "Kadıköy"))
    }

    @Test
    fun `punctuation only finds nothing`() {
        assertFalse(SavedSearch.matches("?!.", "anything"))
        assertEquals(emptyList<SavedHit>(), search("?!."))
    }

    @Test
    fun `own saves come first, then screens and summaries, newest first`() {
        val hits = search("adres")
        assertEquals(
            listOf(SavedKind.MEMORY, SavedKind.MEMORY, SavedKind.LIST, SavedKind.SCREEN, SavedKind.SUMMARY),
            hits.map { it.kind },
        )
        assertEquals("m2", hits[0].id)
        assertEquals(LocalDate.of(1970, 1, 3), hits[0].at)
    }

    @Test
    fun `list title matches too and limit caps the total`() {
        assertEquals(listOf("l2"), search("bakkal").map { it.id })
        assertEquals(2, search("adres", limit = 2).size)
    }

    private fun search(
        q: String,
        limit: Int = 20,
    ) = SavedSearch.search(
        q,
        memories = listOf(mem("m1", "Eski adres: Üsküdar", day), mem("m2", "Yeni adres: Kadıköy", 2 * day)),
        lists = listOf(list("l1", "Taşınma", "- [ ] adres değişikliği", day), list("l2", "Bakkal", "- [ ] süt", day)),
        screens = { query, n ->
            if (SavedSearch.matches(query, "adres formu")) {
                listOf(VaultStore.Entry(LocalDate.of(2026, 11, 1), "10:00", "Chrome", "Kargo", "adres formu")).take(n)
            } else {
                emptyList()
            }
        },
        summaries = { query, n ->
            if (SavedSearch.matches(query, "adres notu")) listOf(Digest(LocalDate.of(2026, 10, 1), "adres notu")).take(n) else emptyList()
        },
        limit = limit,
        zone = ZoneOffset.UTC,
    )
}
