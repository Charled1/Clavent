package dev.clavent.health

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.notify.QuietHours
import kotlinx.coroutines.CancellationException

/** [WaterMemory] in the app's own preferences: due times and counts only, never an amount. */
class SharedWaterStore(context: Context) : WaterStore {
    private val prefs = context.getSharedPreferences("water_ask", Context.MODE_PRIVATE)

    override fun read() =
        WaterMemory(
            answered = prefs.getStringSet("answered", emptySet()).orEmpty().mapNotNull { it.toLongOrNull() }.toSet(),
            shown = prefs.getLong("shown", 0).takeIf { it > 0 },
            ignored = prefs.getInt("ignored", 0),
            restUntil = prefs.getLong("restUntil", 0),
        )

    override fun write(memory: WaterMemory) {
        prefs.edit()
            .putStringSet("answered", memory.answered.map { it.toString() }.toSet())
            .putLong("shown", memory.shown ?: 0)
            .putInt("ignored", memory.ignored)
            .putLong("restUntil", memory.restUntil)
            .apply()
    }
}

/**
 * ADR-0099: shows the water question of the moment (one notification at most), redraws the home screen part and sets the
 * one alarm that wakes [WaterReceiver] next. Silent in quiet hours; the lock screen shows no amounts. Never logs an amount.
 */
class WaterNotifier(
    private val context: Context,
    val desk: WaterDesk,
) {
    /** Safe to call any time: after a wake, a record, an answer or a changed switch. */
    suspend fun refresh() {
        try {
            val manager = context.getSystemService(NotificationManager::class.java)
            when (val ask = desk.look()) {
                null -> manager?.cancel(ID)
                else -> manager?.notify(ID, notification(ask))
            }
            WaterWidget.draw(context, desk.today())
            val alarm = context.getSystemService(AlarmManager::class.java) ?: return
            val wake = desk.nextWake()
            if (wake == null) alarm.cancel(wakeIntent()) else alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, wake, wakeIntent())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            DiagLog.error(TAG, "water refresh failed", e)
        }
    }

    internal fun notification(ask: WaterAsk): Notification {
        val public =
            NotificationCompat.Builder(context, MedNotifier.CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.health_metric_water))
                .build()
        val b =
            NotificationCompat.Builder(context, MedNotifier.CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setCategory(NotificationCompat.CATEGORY_REMINDER)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setWhen(ask.dueAt)
                .setShowWhen(true)
                .setOnlyAlertOnce(true)
                .setSilent(QuietHours.active(context.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE)))
        val res = context.resources
        when (ask) {
            is WaterAsk.Glass ->
                b.setContentTitle(context.getString(R.string.water_ask_title))
                    .setContentIntent(WaterWidget.openHealth(context))
                    .addAction(0, res.getQuantityString(R.plurals.water_glasses, 1, 1), answer(WaterReceiver.ACTION_DRANK, ask.dueAt, 1))
                    .addAction(0, res.getQuantityString(R.plurals.water_glasses, 2, 2), answer(WaterReceiver.ACTION_DRANK, ask.dueAt, 2))
                    .addAction(0, context.getString(R.string.water_none), answer(WaterReceiver.ACTION_DRANK, ask.dueAt, 0))
            is WaterAsk.Day -> {
                val open =
                    PendingIntent.getActivity(
                        context,
                        ID,
                        WaterDayActivity.intent(context, ask.dueAt),
                        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                    )
                b.setContentTitle(dayText(context, ask))
                    .setContentText(context.getString(R.string.water_day_how_many))
                    .setContentIntent(open)
                    .addAction(0, context.getString(R.string.water_day_pick), open)
                    .addAction(0, rightText(context, ask.glasses), answer(WaterReceiver.ACTION_RIGHT, ask.dueAt, 0))
            }
        }
        return b.build()
    }

    private fun answer(
        what: String,
        dueAt: Long,
        glasses: Int,
    ): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            31 * what.hashCode() + glasses,
            Intent(context, WaterReceiver::class.java)
                .setAction(what)
                .putExtra(WaterReceiver.EXTRA_DUE, dueAt)
                .putExtra(WaterReceiver.EXTRA_GLASSES, glasses),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun wakeIntent(): PendingIntent =
        PendingIntent.getBroadcast(
            context,
            WAKE_ID,
            Intent(context, WaterReceiver::class.java).setAction(WaterReceiver.ACTION_WAKE),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    companion object {
        const val ID = 0x57A7
        private const val WAKE_ID = 0x57A8
        private const val TAG = "water"

        /** "Bugün 3 bardak yazılı, genelde 7 içiyorsun."; the usual day only when it is known. */
        fun dayText(
            context: Context,
            ask: WaterAsk.Day,
        ): String {
            val usual = ask.usual
            return when {
                ask.glasses == 0 && usual == null -> context.getString(R.string.water_day_empty)
                ask.glasses == 0 -> context.getString(R.string.water_day_empty_usual, usual)
                usual == null -> context.resources.getQuantityString(R.plurals.water_day_written, ask.glasses, ask.glasses)
                else -> context.resources.getQuantityString(R.plurals.water_day_usual, ask.glasses, ask.glasses, usual)
            }
        }

        fun rightText(
            context: Context,
            glasses: Int,
        ): String = if (glasses == 0) context.getString(R.string.water_day_leave) else context.getString(R.string.water_day_right, glasses)

        /** Minute of the day quiet hours begin, when they are on. */
        fun quietStart(context: Context): Int? {
            val p = context.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE)
            val from = p.getString(QuietHours.KEY_FROM, null)
            val stored = if (p.contains(QuietHours.KEY_ENABLED)) p.getBoolean(QuietHours.KEY_ENABLED, false) else null
            if (!QuietHours.enabled(stored, from, p.getString(QuietHours.KEY_TO, null))) return null
            return QuietHours.parse(from ?: QuietHours.NIGHT_FROM)?.let { (h, m) -> h * 60 + m }
        }
    }
}
