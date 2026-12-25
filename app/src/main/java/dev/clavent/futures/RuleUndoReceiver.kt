package dev.clavent.futures

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.clavent.ClaventApp
import dev.clavent.diag.DiagLog
import kotlin.concurrent.thread

/**
 * "Undo" on a rule change notice (ADR-0079). Not exported; only the notice's PendingIntent reaches it, and Android
 * asks for the unlock first, so nobody holding a locked phone can move a rule.
 */
class RuleUndoReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext as? ClaventApp ?: return
        val id = intent.getStringExtra(EXTRA_CHANGE) ?: return
        val pending = goAsync()
        thread(name = "rule-undo") {
            try {
                val change = app.futures.store.ruleChanges().firstOrNull { it.id == id }
                if (change != null) {
                    app.futuresDesk.notifier.ruleUndone(change, app.agentRules.undo(id))
                }
            } catch (error: Exception) {
                DiagLog.error("futures-notify", "undo failed", error)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_CHANGE = "changeId"
    }
}
