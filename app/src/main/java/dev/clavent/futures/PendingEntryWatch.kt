package dev.clavent.futures

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import dev.clavent.ClaventApp
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Checks what waits on the exchange until nothing is left: limit entries, whose fill must get its stop and target within
 * seconds, and open positions that follow a plan (ADR-0088).
 *
 * The wake lock ([hold]/[release]) is taken only around each [check] (perf/keepalive-idle B): the pauses
 * between checks sleep with the lock released. [PendingEntryReceiver] requests a backup wake-up
 * (Android may defer it in Doze) if checks stop — instead of holding a partial wake lock for the whole wait.
 */
class PendingEntryWatch(
    private val waiting: suspend () -> Boolean,
    private val check: suspend () -> Unit,
    private val hold: () -> Unit,
    private val release: () -> Unit,
    private val armBackup: () -> Unit = {},
    private val cancelBackup: () -> Unit = {},
    private val pauseMs: Long = 3_000L,
    /** Waits [pauseMs], or until the given wait for the next call of [run] is over. */
    private val sleep: suspend (suspend () -> Unit) -> Unit = { call -> withTimeoutOrNull(pauseMs) { call() } },
) {
    private val running = Mutex()
    private val calls = MutableStateFlow(0L)

    /**
     * Checks until nothing is left. While that already runs, a call ends its pause: in deep sleep a pause does not count on,
     * so the alarm has to.
     */
    suspend fun run() {
        calls.update { it + 1 }
        var seen = 0L
        // Asked again after the lock is free: a call that came while the last check ended is not lost.
        while (calls.value != seen && running.tryLock()) {
            try {
                seen = untilNothingWaits()
            } finally {
                running.unlock()
            }
        }
    }

    /** Returns the number of calls at the time it found nothing left. */
    private suspend fun untilNothingWaits(): Long {
        var armed = false
        while (true) {
            val call = calls.value
            if (!waiting()) {
                // Reached only after confirming there is nothing left. A killed/cancelled
                // watcher or a failed store read leaves its last alarm in place.
                if (armed) cancelBackup()
                return call
            }
            hold()
            try {
                // Alarm permission or service failures must never suppress the actual order check.
                try {
                    armBackup()
                    armed = true
                } catch (error: RuntimeException) {
                    DiagLog.error("futures-pending", "backup unavailable", error)
                }
                check()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                DiagLog.error("futures-pending", "check failed", error)
            } finally {
                release()
            }
            sleep { calls.first { it != call } }
        }
    }
}

/** Wakes the watches if the phone slept through a pause or the process was killed; not exported, only their own alarms reach it. */
class PendingEntryReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        (context.applicationContext as? ClaventApp)?.wakeFuturesWatches()
    }

    /** Each watch has its own, so the one that ends first leaves the other's alone. */
    enum class Alarm(
        val everyMs: Long,
    ) {
        ENTRIES(60_000L),

        /** The stop and target are on the exchange; the steps of the plan can wait a little. */
        POSITIONS(5 * 60_000L),
    }

    companion object {
        fun schedule(
            context: Context,
            alarm: Alarm,
        ) {
            val alarms = context.getSystemService(AlarmManager::class.java) ?: return
            val at = SystemClock.elapsedRealtime() + alarm.everyMs
            val operation = intent(context, alarm)
            try {
                alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, operation)
            } catch (_: SecurityException) {
                alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, operation)
            }
        }

        fun cancel(
            context: Context,
            alarm: Alarm,
        ) {
            context.getSystemService(AlarmManager::class.java)?.cancel(intent(context, alarm))
        }

        private fun intent(
            context: Context,
            alarm: Alarm,
        ): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                alarm.ordinal,
                Intent(context, PendingEntryReceiver::class.java),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
    }
}
