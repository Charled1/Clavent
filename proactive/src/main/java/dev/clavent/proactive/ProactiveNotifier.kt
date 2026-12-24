package dev.clavent.proactive

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.clavent.proactive.R as PR
import dev.clavent.diag.DiagLog

/**
 * Posts a Proactive notification (spec §5.4 step 5). Only the content-free line goes out; a tap opens the Proactive
 * screen, where the card holds the details. Private visibility with a generic public version for the lock screen.
 */
// G2/A1 seams: the tap intent (app's MainActivity) and the status icon are injected by the app.
class ProactiveNotifier(
    private val context: Context,
    private val openIntent: (Context, String) -> Intent,
    private val iconRes: Int,
) {
    fun post(
        card: ProactiveCard,
        line: String,
        /** The screen a tap opens. */
        destination: String = DESTINATION,
    ): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(PR.string.channel_proactive), NotificationManager.IMPORTANCE_DEFAULT),
        )
        if (manager.getNotificationChannel(CHANNEL)?.importance == NotificationManager.IMPORTANCE_NONE) return false
        val open =
            PendingIntent.getActivity(
                context,
                // One request code per screen, or the newest notification would change where the older ones lead.
                REQUEST + destination.hashCode(),
                openIntent(context, destination),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val public =
            NotificationCompat.Builder(context, CHANNEL).setSmallIcon(iconRes)
                .setContentTitle(context.getString(PR.string.proactive_notif_public)).build()
        val n =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(iconRes)
                .setContentTitle(context.getString(PR.string.proactive_notif_title))
                .setContentText(line)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
        return runCatching { manager.notify(TAG, card.id.hashCode(), n) }.onFailure { DiagLog.error(TAG, "notify", it) }.isSuccess
    }

    companion object {
        private const val CHANNEL = "proactive"
        private const val TAG = "proactive-notify"
        private const val REQUEST = 31
        const val DESTINATION = "PROACTIVE"
    }
}
