package dev.clavent.tools.notify

import android.app.Notification

/**
 * Orion t10 B7/B10: Orion's own reminders and price alerts were invisible to notif_read/notif_search, so the agent
 * reported them as missing. One-off ones are kept; the ongoing service notifications (engine, phone-mcp, watchdog) are not.
 */
object OwnNotifications {
    private const val ONGOING = Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE or Notification.FLAG_NO_CLEAR

    fun keep(flags: Int): Boolean = flags and ONGOING == 0
}
