package dev.clavent.budget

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
import dev.clavent.notify.QuietHours
import java.time.LocalDate
import java.time.YearMonth

/**
 * G: warns once at 80% and once at 100% of a category's monthly limit, after any budget write, and at most once a day
 * when recurring records wait for the user's OK (they are never added on their own). During quiet hours
 * nothing is posted or marked, so the next check after them posts it. The text stays private on the lock screen and
 * never goes to the log.
 */
class BudgetNotifier(
    private val context: Context,
    private val month: () -> Month,
    private val rules: BudgetRules,
    private val today: () -> LocalDate = LocalDate::now,
) {
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun check() {
        if (QuietHours.active(context.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE))) return
        remindPending()
        val limitMap = rules.limits()
        if (limitMap.isEmpty()) return
        val result = LimitAlerts.check(month(), limitMap, prefs.getStringSet(KEY_SENT, emptySet()).orEmpty())
        if (result.alerts.isNotEmpty() && !NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        result.alerts.forEach(::post)
        prefs.edit().putStringSet(KEY_SENT, result.sent).apply()
    }

    /** One reminder of the pay cycle; false: not now, so the caller keeps it for later. */
    fun post(
        title: String,
        text: String,
        id: Int,
    ): Boolean {
        if (QuietHours.active(context.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE))) return false
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return false
        show(title, text, id)
        return true
    }

    private fun remindPending() {
        val day = today().toString()
        if (prefs.getString(KEY_REMINDED, null) == day) return
        val count = RecurringCatchUp.pending(rules, today()).sumOf { it.dates.size }
        if (count == 0 || !NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        show(context.getString(R.string.budget_recurring_title), context.getString(R.string.budget_recurring_notif, count), PENDING_ID)
        prefs.edit().putString(KEY_REMINDED, day).apply()
    }

    private fun post(a: LimitAlerts.Alert) {
        val text =
            context.getString(
                if (a.threshold >= 100) R.string.budget_limit_notif_100 else R.string.budget_limit_notif_80,
                a.category,
                Money.format(a.spent),
                Money.format(a.limit),
            )
        show(context.getString(R.string.budget_limit_notif_title), text, a.category.hashCode())
    }

    private fun show(
        title: String,
        text: String,
        id: Int,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_budget), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open =
            PendingIntent.getActivity(
                context,
                REQUEST,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, "BUDGET")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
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
        runCatching { manager.notify(TAG, id, n) }.onFailure { DiagLog.error(TAG, "notify", it) }
    }

    companion object {
        const val CHANNEL = "budget"
        const val PREFS = "budget_alerts"
        private const val KEY_SENT = "sent"
        private const val KEY_REMINDED = "pending_reminded"
        private const val PENDING_ID = 1
        private const val TAG = "BudgetNotifier"
        private const val REQUEST = 7302

        fun current(store: BudgetStore): () -> Month = { store.read(YearMonth.now()) }
    }
}
