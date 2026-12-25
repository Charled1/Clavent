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
import dev.clavent.health.ui.trialCue
import dev.clavent.notify.QuietHours
import dev.clavent.ui.nav.Destination
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import java.time.LocalDate
import kotlin.concurrent.thread

/** The trial's one notification and its one alarm (ADR-0113). It shows no value and no interim result. */
class TrialNotifier(
    private val context: Context,
    val desk: TrialDesk,
) {
    private var shown: TrialAsk? = null

    /** Safe to call any time: after a wake, a reading, an answer, a start or an end. */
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
            if (wake == null) alarm.cancel(send(TrialReceiver.WAKE)) else alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, send(TrialReceiver.WAKE))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DiagLog.error("health", "trial refresh failed", e)
        }
    }

    internal fun notification(ask: TrialAsk): Notification {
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
                .setAutoCancel(ask !is TrialAsk.Check)
                .setContentIntent(if (ask is TrialAsk.Check && ask.measure) WeekNotifier.openPressure(context) else openTrial(context))
                .setSilent(QuietHours.active(context.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE)))
        when (ask) {
            is TrialAsk.Cue -> b.setContentTitle(trialCue(context, ask.setup, ask.on)).setContentText(context.getString(R.string.trial_day, ask.day))
            is TrialAsk.Check -> {
                val measure = context.getString(if (ask.setup.evening) R.string.health_week_ask_evening else R.string.health_week_ask_morning)
                val asked = ask.asked?.let { context.getString(R.string.trial_asked) }
                b.setContentTitle(if (ask.measure) measure else asked)
                    .setContentText(if (ask.measure && asked != null) asked else context.getString(R.string.trial_day, ask.day))
                if (ask.asked != null) {
                    b.addAction(0, context.getString(R.string.trial_yes), send(TrialReceiver.YES, ask.asked))
                        .addAction(0, context.getString(R.string.trial_no), send(TrialReceiver.NO, ask.asked))
                }
            }
            TrialAsk.Result -> b.setContentTitle(context.getString(R.string.trial_over)).setContentText(context.getString(R.string.trial_over_look))
        }
        return b.build()
    }

    /** The day travels with the button: yesterday's notification must not answer for another day. */
    private fun send(
        what: String,
        day: LocalDate? = null,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            ID,
            Intent(context, TrialReceiver::class.java).setAction(what).putExtra(TrialReceiver.DAY, day?.toString()),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        const val ID = 0x57B1

        fun openTrial(context: Context): PendingIntent =
            PendingIntent.getActivity(
                context,
                ID,
                Intent(context, MainActivity::class.java)
                    .putExtra(MainActivity.EXTRA_TAB, Destination.HEALTH.name)
                    .putExtra(MainActivity.EXTRA_HEALTH_TRIAL, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
    }
}

/** The alarm, the two answers, and boot / app update (both clear the alarm). Not exported. */
class TrialReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val notifier = (context.applicationContext as? ClaventApp)?.healthDesk?.trials ?: return
        val pending = goAsync()
        thread(name = "health-trial") {
            try {
                runBlocking { handle(notifier, intent.action, intent.getStringExtra(DAY)) }
            } catch (e: Exception) {
                DiagLog.error("health", "trial action failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val WAKE = "dev.clavent.health.TRIAL_WAKE"
        const val YES = "dev.clavent.health.TRIAL_YES"
        const val NO = "dev.clavent.health.TRIAL_NO"
        const val DAY = "day"

        internal suspend fun handle(
            notifier: TrialNotifier,
            action: String?,
            day: String?,
        ) {
            val date = day?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
            if (date != null && (action == YES || action == NO)) notifier.desk.answer(date, action == YES)
            notifier.refresh()
        }
    }
}
