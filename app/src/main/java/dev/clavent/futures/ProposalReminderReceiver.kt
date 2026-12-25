package dev.clavent.futures

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.clavent.ClaventApp
import dev.clavent.diag.DiagLog
import kotlin.concurrent.thread

/** The second call for a proposal still waiting near its end. Not exported; only the alarm's PendingIntent reaches it. */
class ProposalReminderReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext as? ClaventApp ?: return
        val id = intent.getStringExtra(EXTRA_PROPOSAL) ?: return
        val pending = goAsync()
        thread(name = "proposal-reminder") {
            try {
                app.futuresDesk.notifier.remind(app.futures.store.proposal(id), app.futures.clock())
            } catch (error: Exception) {
                DiagLog.error("futures-notify", "reminder failed", error)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        const val EXTRA_PROPOSAL = "proposalId"
    }
}
