package dev.clavent.keepalive

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import dev.clavent.ClaventApp
import dev.clavent.diag.DiagLog
import dev.clavent.futures.TradingDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.ZoneId

/**
 * Wakes the phone just before the trading day starts. The snapshot is taken only in the day's first five seconds
 * (ADR-0024), and a coroutine's delay does not run on while the phone sleeps: without this alarm a sleeping phone missed
 * it and the daily loss rule then blocked every real entry of the day (ADR-0096).
 */
class DayStartReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext as? ClaventApp ?: return
        if (!schedule(context, app.futuresSettings.hasCredentials())) return
        val lock =
            context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clavent:day-start").apply { setReferenceCounted(false) }
        lock.acquire(HOLD_MS)
        app.scope.launch(Dispatchers.IO) {
            try {
                if (app.futuresSettings.hasCredentials()) capture(app)
            } finally {
                lock.release()
            }
        }
    }

    private suspend fun capture(app: ClaventApp) {
        val until = System.currentTimeMillis() + HOLD_MS - 1_000L
        val schedule = DayStartSchedule(TradingDay.zone)
        while (true) {
            val now = System.currentTimeMillis()
            val wait = schedule.waitMs(now)
            if (now + wait > until) return
            if (wait > 0L) {
                delay(wait)
                continue
            }
            val captured =
                runCatching { app.futures.sync.captureDayStart() }
                    .onFailure { DiagLog.error("futures-day-start", "midnight snapshot failed", it) }
                    .getOrDefault(false)
            if (captured) return
            schedule.record(now, false)
        }
    }

    companion object {
        private const val HOLD_MS = 30_000L

        /** The radio needs a moment after deep sleep. */
        private const val EARLY_MS = 15_000L

        internal fun nextAt(
            now: Long,
            zone: ZoneId = TradingDay.zone,
        ): Long {
            val tomorrow = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().plusDays(1)
            val at = tomorrow.atStartOfDay(zone).toInstant().toEpochMilli() - EARLY_MS
            // The alarm itself runs in these last seconds: the next one is tomorrow's.
            return if (at > now) at else tomorrow.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli() - EARLY_MS
        }

        fun schedule(
            context: Context,
            connected: Boolean,
        ): Boolean {
            val alarms = context.getSystemService(AlarmManager::class.java) ?: return false
            val at = nextAt(System.currentTimeMillis())
            val operation =
                PendingIntent.getBroadcast(
                    context,
                    0,
                    Intent(context, DayStartReceiver::class.java),
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
                )
            if (!connected) {
                alarms.cancel(operation)
                return false
            }
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
            } catch (_: SecurityException) {
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, operation)
            }
            return true
        }
    }
}
