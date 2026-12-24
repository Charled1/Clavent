package dev.clavent.chat

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrawerFilterTest {
    private val system = ChatHistory.Entry("s", "", 0L, system = true)
    private val chat = ChatHistory.Entry("c", "Günümü nasıl planlayabilirim", 0L)

    @Test fun system_entry_found_by_label() {
        assertTrue(matchesQuery(system, "otomatik", "Otomatik görev"))
        assertTrue(matchesQuery(system, "GÖREV", "Otomatik görev"))
        assertFalse(matchesQuery(system, "plan", "Otomatik görev"))
    }

    @Test fun title_match_unchanged() {
        assertTrue(matchesQuery(chat, "planlaya", "Otomatik görev"))
        assertTrue(matchesQuery(chat, "  günümü ", "Otomatik görev"))
        assertFalse(matchesQuery(chat, "otomatik", "Otomatik görev"))
    }
}
