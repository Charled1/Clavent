package dev.clavent.tools.notify

import android.app.Notification
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Orion t10 B7/B10: notif_read never showed Orion's own reminder or price alert, so the agent said "it did not come". */
class OwnNotificationTest {
    private fun entry(key: String) = NotificationEntry(key, "dev.clavent", "Hatırlatma", "t10 hatırlatma", 1_000, false)

    @Test
    fun `an own notification is readable but starts no automation`() {
        val store = NotificationStore()
        assertTrue(store.add(entry("k1"), emit = false))
        assertEquals(listOf("k1"), store.recent(10).map { it.key })
        val emitted = runBlocking { withTimeoutOrNull(100) { store.posted.first() } }
        assertNull(emitted)
    }

    @Test
    fun `only Orion's one-off notifications are kept, not its ongoing service ones`() {
        assertTrue(OwnNotifications.keep(0))
        assertTrue(OwnNotifications.keep(Notification.FLAG_AUTO_CANCEL))
        assertFalse(OwnNotifications.keep(Notification.FLAG_ONGOING_EVENT))
        assertFalse(OwnNotifications.keep(Notification.FLAG_FOREGROUND_SERVICE))
        assertFalse(OwnNotifications.keep(Notification.FLAG_NO_CLEAR))
    }
}
