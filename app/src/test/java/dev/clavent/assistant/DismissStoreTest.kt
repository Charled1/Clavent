package dev.clavent.assistant

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class DismissStoreTest {
    private var saved: Set<String> = emptySet()
    private var today = LocalDate.of(2026, 11, 14)

    private fun store() = DismissStore(load = { saved }, save = { saved = it }, today = { today })

    @Test fun dismissed_today_hidden() {
        val s = store()
        assertFalse(s.isDismissed("bill:k1"))
        s.dismiss("bill:k1")
        assertTrue(s.isDismissed("bill:k1"))
        assertTrue(store().isDismissed("bill:k1")) // survives a restart
        assertEquals(setOf("2026-11-14|bill:k1"), saved)
    }

    @Test fun dismiss_expires_next_day() {
        store().dismiss("morning:2026-11-14")
        today = LocalDate.of(2026, 11, 15)
        assertFalse(store().isDismissed("morning:2026-11-14"))
    }

    @Test fun old_days_are_pruned_on_save() {
        saved = setOf("2026-11-13|old", "2026-11-14|keep")
        store().dismiss("new")
        assertEquals(setOf("2026-11-14|keep", "2026-11-14|new"), saved)
    }

    @Test fun cap_resets_next_day() {
        val s = store()
        s.dismiss("bill:a:d")
        s.dismiss("missed:1:d")
        assertEquals(setOf("bill:a:d", "missed:1:d"), s.todayIds())
        today = LocalDate.of(2026, 11, 15)
        assertTrue(s.todayIds().isEmpty())
    }
}
