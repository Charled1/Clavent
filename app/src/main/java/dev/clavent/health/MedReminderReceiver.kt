package dev.clavent.health

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.clavent.ClaventApp
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.runBlocking
import kotlin.concurrent.thread

/**
 * The reminder alarm, the Aldım / 30 dk / Atla buttons, and boot / app update (both clear the alarm; any other action
 * sets it again). Not exported: only this app's PendingIntents and the system's broadcasts reach it.
 */
class MedReminderReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext as? ClaventApp ?: return
        val notifier = app.healthDesk.medicines
        val key =
            DoseKey(intent.getLongExtra(EXTRA_MED, -1), intent.getLongExtra(EXTRA_DUE, -1)).takeIf { it.medId >= 0 && it.dueAt >= 0 }
        val pending = goAsync()
        thread(name = "med-reminder") {
            try {
                runBlocking {
                    when {
                        intent.action == ACTION_TAKEN && key != null -> notifier.answer(key, DoseStatus.TAKEN)
                        intent.action == ACTION_SKIP && key != null -> notifier.answer(key, DoseStatus.SKIPPED)
                        intent.action == ACTION_SNOOZE && key != null -> notifier.snooze(key)
                        else -> notifier.refresh()
                    }
                }
            } catch (e: Exception) {
                DiagLog.error("health-remind", "reminder action failed", e)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val ACTION_WAKE = "dev.clavent.health.MED_WAKE"
        const val ACTION_TAKEN = "dev.clavent.health.MED_TAKEN"
        const val ACTION_SNOOZE = "dev.clavent.health.MED_SNOOZE"
        const val ACTION_SKIP = "dev.clavent.health.MED_SKIP"
        const val EXTRA_MED = "medId"
        const val EXTRA_DUE = "dueAt"
    }
}
