package dev.clavent.health

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.notify.QuietHours
import dev.clavent.ui.nav.Destination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

/** The measuring week's one notification and the one alarm that wakes it (ADR-0113). It shows no value, anywhere. */
class WeekNotifier(
    private val context: Context,
    val desk: WeekDesk,
) {
    private var shown: WeekAsk? = null

    /** Safe to call any time: after a wake, a reading, an answer or a changed plan. */
    suspend fun refresh() {
        try {
            val manager = context.getSystemService(NotificationManager::class.java)
            val ask = desk.look()
            if (ask == null) {
                manager?.cancel(ID)
            } else if (ask != shown) {
                manager?.notify(ID, notification(ask))
            }
            shown = ask
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            val wake = desk.nextWake()
            if (wake == null) alarm.cancel(send(WeekReceiver.WAKE)) else alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, send(WeekReceiver.WAKE))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DiagLog.error("health", "measuring week refresh failed", e)
        }
    }

    internal fun notification(ask: WeekAsk): Notification {
        val public =
            NotificationCompat.Builder(context, MedNotifier.CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.settings_health))
                .build()
        val b =
            NotificationCompat.Builder(context, MedNotifier.CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setOnlyAlertOnce(true)
                .setAutoCancel(ask is WeekAsk.Result)
                .setContentIntent(openPressure(context))
                .setSilent(QuietHours.active(context.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE)))
        when (ask) {
            is WeekAsk.Measure ->
                b.setContentTitle(context.getString(if (ask.evening) R.string.health_week_ask_evening else R.string.health_week_ask_morning))
                    .setContentText(
                        if (ask.readings == 0) {
                            context.getString(R.string.health_week_ask_twice, ask.day)
                        } else {
                            context.getString(R.string.health_week_ask_again)
                        },
                    )
            WeekAsk.Result ->
                b.setContentTitle(context.getString(R.string.health_week_over)).setContentText(context.getString(R.string.health_week_over_look))
            WeekAsk.Offer ->
                b.setContentTitle(context.getString(R.string.health_week_due))
                    .setContentText(context.getString(R.string.health_week_due_why))
                    .addAction(0, context.getString(R.string.health_week_start), send(WeekReceiver.START))
                    .addAction(0, context.getString(R.string.health_week_later), send(WeekReceiver.LATER))
        }
        return b.build()
    }

    private fun send(what: String): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            ID,
            Intent(context, WeekReceiver::class.java).setAction(what),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        const val ID = 0x57B0

        /** Straight to the two number fields: a reading is at most two taps away. */
        fun openPressure(context: Context): PendingIntent =
            PendingIntent.getActivity(
                context,
                ID,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, Destination.HEALTH.name)
                    .putExtra(MainActivity.EXTRA_HEALTH_METRIC, HealthMetric.BLOOD_PRESSURE.key)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}

/** The alarm, the offer's two buttons, and boot / app update (both clear the alarm). Not exported. */
class WeekReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val notifier = (context.applicationContext as? ClaventApp)?.healthDesk?.week ?: return
        val pending = goAsync()
        thread(name = "health-week") {
            try {
                runBlocking { handle(notifier, intent.action) }
            } catch (e: Exception) {
                DiagLog.error("health", "measuring week action failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val WAKE = "dev.clavent.health.WEEK_WAKE"
        const val START = "dev.clavent.health.WEEK_START"
        const val LATER = "dev.clavent.health.WEEK_LATER"

        internal suspend fun handle(
            notifier: WeekNotifier,
            action: String?,
        ) {
            when (action) {
                START -> notifier.desk.start()
                LATER -> notifier.desk.later()
            }
            notifier.refresh()
        }
    }
}
