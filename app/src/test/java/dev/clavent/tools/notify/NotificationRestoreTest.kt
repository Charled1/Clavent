package dev.clavent.tools.notify

import org.junit.Assert.assertEquals
import org.junit.Test

class NotificationRestoreTest {
    @Test fun restore_dedupes_within_batch_and_against_live() {
        val s = NotificationStore()
        s.add(NotificationEntry("live", "com.whatsapp", "Ali", "selam", 120_000))
        s.restore(
            listOf(
                NotificationEntry("restored:a:1", "com.whatsapp", "Ali", "selam", 120_000),
                NotificationEntry("restored:a:2", "com.whatsapp", "Veli", "naber", 60_000),
                NotificationEntry("restored:b:1", "com.whatsapp", "Veli", "naber", 60_000),
            ),
        )
        assertEquals(listOf("Ali", "Veli"), s.recent(10).map { it.title })
    }
}
