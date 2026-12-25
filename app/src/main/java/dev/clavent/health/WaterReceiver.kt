package dev.clavent.health

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.clavent.ClaventApp
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

/**
 * The water alarm, the notification's buttons, "+1 glass" on the home screen, and boot / app update (both clear the
 * alarm). Not exported: only this app's PendingIntents and the system's broadcasts reach it.
 */
class WaterReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val notifier = (context.applicationContext as? ClaventApp)?.healthDesk?.water ?: return
        val pending = goAsync()
        thread(name = "water") {
            try {
                runBlocking { handle(notifier, intent) }
            } catch (e: Exception) {
                DiagLog.error("water", "water action failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_WAKE = "dev.clavent.health.WATER_WAKE"
        const val ACTION_DRANK = "dev.clavent.health.WATER_DRANK"
        const val ACTION_RIGHT = "dev.clavent.health.WATER_RIGHT"
        const val ACTION_ADD = "dev.clavent.health.WATER_ADD"
        const val EXTRA_DUE = "dueAt"
        const val EXTRA_GLASSES = "glasses"
        private const val MAX_GLASSES = 2

        internal suspend fun handle(
            notifier: WaterNotifier,
            intent: Intent,
        ) {
            val due = intent.getLongExtra(EXTRA_DUE, -1).takeIf { it > 0 }
            when (intent.action) {
                ACTION_ADD -> notifier.desk.add()
                ACTION_DRANK -> if (due != null) notifier.desk.drank(due, intent.getIntExtra(EXTRA_GLASSES, 0).coerceIn(0, MAX_GLASSES))
                ACTION_RIGHT -> if (due != null) notifier.desk.closeDay(due, null)
            }
            notifier.refresh()
        }
    }
}
