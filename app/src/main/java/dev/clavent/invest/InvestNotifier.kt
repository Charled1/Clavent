package dev.clavent.invest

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

/** Posts the 10:00/20:00 investment note. The text stays private on the lock screen and never goes to the log. */
class InvestNotifier(
    private val context: Context,
) {
    fun post(text: String) {
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_invest), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open =
            PendingIntent.getActivity(
                context,
                REQUEST,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, "BUDGET")
                    .putExtra(MainActivity.EXTRA_BUDGET_TAB, MainActivity.BUDGET_TAB_INVEST)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val title = context.getString(R.string.invest_notif_title)
        val public =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(title)
                .build()
        val n =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(title)
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build()
        runCatching { manager.notify(TAG, ID, n) }.onFailure { DiagLog.error(TAG, "notify", it) }
    }

    private companion object {
        const val CHANNEL = "invest"
        const val TAG = "InvestNotifier"
        const val ID = 1
        const val REQUEST = 7301
    }
}
