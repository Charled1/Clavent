package dev.clavent.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.clavent.ClaventApp
import dev.clavent.diag.DiagLog
import dev.clavent.keepalive.KeepAliveService
import kotlin.concurrent.thread

/**
 * B5 boot persistence: a reboot (or an app update) clears every alarm, so after one this receiver re-arms
 * the enabled tasks' alarms without the user opening Clavent. It asks the keepalive service to start (which
 * also drives the scheduler loop and the connector ticks) and re-syncs the alarms directly, so reminders
 * are armed even when the background service start is refused. RECEIVE_BOOT_COMPLETED already covers this
 * receiver (declared for the medication reminders, ADR-0045); exported=false keeps it system-broadcast only.
 */
class AutomationBootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        val app = context.applicationContext as? ClaventApp
        if (app == null || app.startupFailure.value != null) return
        val action = intent?.action
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val pending = goAsync()
        thread(name = "automation-boot") {
            try {
                runCatching { rearm(app) }.onFailure { DiagLog.error(TAG, "rearm failed", it) }
            } finally {
                pending.finish()
            }
        }
    }

    private fun rearm(app: ClaventApp) {
        // Only wake the full keepalive service when enabled work exists; the alarms below are armed either way.
        if (app.tasks.store.all().any { it.enabled }) {
            KeepAliveService.start(app)
        }
        app.tasks.resyncAlarms()
    }

    companion object {
        private const val TAG = "automation-boot"
    }
}
