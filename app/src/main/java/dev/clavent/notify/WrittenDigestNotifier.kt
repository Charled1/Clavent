package dev.clavent.notify

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.memory.DigestSlot

/**
 * The written digest's notification, on the existing quiet "suggestions" channel. Only the generic ready line
 * goes out (never digest content on the lock screen); a tap opens Today, where the digest card is.
 */
class WrittenDigestNotifier(private val context: Context) {
    fun post(slot: DigestSlot): Boolean {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL,
                context.getString(R.string.channel_suggestions),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
        val open =
            PendingIntent.getActivity(
                context,
                REQUEST,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, "TODAY")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val title =
            context.getString(
                if (slot == DigestSlot.MORNING) R.string.digest_notif_morning else R.string.digest_notif_evening,
            )
        val public =
            NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.digest_notif_ready)).build()
        val notification =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(title)
                .setContentText(context.getString(R.string.digest_notif_ready))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setSilent(true)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
        val ok =
            runCatching { manager.notify(TAG, slot.name.hashCode(), notification) }
                .onFailure { DiagLog.error(TAG, "notify", it) }.isSuccess
        if (ok) DiagLog.log(TAG, "posted $slot")
        return ok
    }

    private companion object {
        const val CHANNEL = "suggestions"
        const val TAG = "written-digest"
        const val REQUEST = 47
    }
}
