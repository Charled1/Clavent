package dev.clavent.futures

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ClipboardManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The notice about a refused Binance key names the address to add, and its button copies exactly that. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class KeyAlertNoticeTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager = app.getSystemService(NotificationManager::class.java)

    private fun posted(alert: KeyAlert): Notification {
        FuturesNotifier(app).keyRejected(alert)
        return shadowOf(manager).allNotifications.single()
    }

    @Test fun theButtonCopiesTheAddress() {
        val notice = posted(KeyAlert(networkChanged = true, ip = "203.0.113.7"))
        assertTrue(notice.extras.getCharSequence("android.bigText").toString().contains("203.0.113.7"))
        val action = notice.actions.single()
        val intent = shadowOf(action.actionIntent).savedIntent
        assertEquals(CopyIpReceiver::class.java.name, intent.component?.className)
        CopyIpReceiver().onReceive(app, intent)
        assertEquals(
            "203.0.113.7",
            app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text.toString(),
        )
    }

    @Test fun withoutAnAddressThereIsNoButton() {
        assertNull(posted(KeyAlert(networkChanged = false)).actions)
    }
}
