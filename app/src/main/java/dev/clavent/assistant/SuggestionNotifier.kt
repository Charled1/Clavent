package dev.clavent.assistant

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

/**
 * Turns the few urgent suggestions [NotifyPolicy] picks into quiet notifications. The lock screen sees only "your
 * assistant has a suggestion"; a tap opens the empty chat, where the card is — the notification itself never sends
 * anything to Claude. [sent] records what was notified today ("yyyy-MM-dd|id", same format as dismissals).
 */
class SuggestionNotifier(
    private val context: Context,
    private val enabled: () -> Boolean,
    private val sent: DismissStore,
    /** Urgent cards the user already saw on the empty chat today; never notified afterwards. */
    private val seen: DismissStore,
    private val isDismissed: (String) -> Boolean,
    private val showing: () -> Boolean,
) {
    @Synchronized
    fun onPublish(current: List<Suggestion>) {
        val showingNow = showing()
        NotifyPolicy.seenNow(current, showingNow).forEach(seen::dismiss)
        val picked = NotifyPolicy.pick(current, sent.todayIds(), isDismissed, showingNow, enabled(), seen.todayIds())
        if (picked.isEmpty()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        // Notifications off for the app: nothing goes out, so nothing uses up the quota.
        val allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        if (!allowed) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_suggestions), NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null, null)
                enableVibration(false)
            },
        )
        val open =
            PendingIntent.getActivity(
                context,
                REQUEST,
                Intent(context, MainActivity::class.java).setAction(MainActivity.ACTION_NEW_CHAT)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val title = context.getString(R.string.sugg_notif_title)
        val public =
            NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.sugg_notif_public)).build()
        picked.forEach { s ->
            val n =
                NotificationCompat.Builder(context, CHANNEL)
                    .setSmallIcon(R.drawable.ic_stat_clavent)
                    .setContentTitle(title)
                    .setContentText(line(NotifyPolicy.notificationLine(s)))
                    .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                    .setPublicVersion(public)
                    .setSilent(true)
                    .setAutoCancel(true)
                    .setContentIntent(open)
                    .build()
            val ok = runCatching { manager.notify(TAG, s.id.hashCode(), n) }.onFailure { DiagLog.error(TAG, "notify", it) }.isSuccess
            if (NotifyPolicy.countsTowardQuota(ok, allowed)) sent.dismiss(s.id)
        }
        // Count only, never the content (rule 6).
        DiagLog.log(TAG, "notified ${picked.size}")
    }

    private companion object {
        const val CHANNEL = "suggestions"
        const val TAG = "suggest-notify"
        const val REQUEST = 30
    }

    private fun line(l: WidgetLine): String =
        when (l) {
            is WidgetLine.Text -> l.text
            is WidgetLine.Res -> if (l.arg != null) context.getString(l.id, l.arg) else context.getString(l.id)
        }
}
