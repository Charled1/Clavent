package dev.clavent.approval

import android.app.NotificationManager
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.ApprovalHost
import dev.clavent.policy.ApprovalHosts
import dev.clavent.policy.WorkMode

/** The approval center, its answers from the notification shade, and the cards a dead process left there. */
internal fun wireApprovals(app: ClaventApp): ApprovalCenter {
    val approvals =
        ApprovalCenter(
            app,
            workMode = { app.settings.workMode.value },
            log = { tag, message -> DiagLog.log(tag, message) },
            iconRes = R.drawable.ic_stat_clavent,
            channelNameRes = R.string.channel_approvals,
            allowRes = R.string.approve_allow,
            denyRes = R.string.approve_deny,
        )
    // G2/A1: the :policy ApprovalReceiver answers notification taps through this host.
    ApprovalHosts.current =
        object : ApprovalHost {
            override val approvals: ApprovalCenter get() = app.approvals

            override fun stopEverything() = app.stopEverything()

            override fun log(
                tag: String,
                message: String,
            ) = DiagLog.log(tag, message)
        }
    if (app.settings.workMode.value == WorkMode.ASK) approvals.setFull(false)
    // UX bulgusu 4: approval cards live only in this process, so approval notifications left over from a dead
    // process can never be answered — cancel them at startup instead of leaving silent buttons in the shade.
    // (Only their count is logged, never their content.)
    runCatching {
        val manager = app.getSystemService(NotificationManager::class.java)
        val channel = ApprovalCenter.CHANNEL
        val leftover = manager.activeNotifications.filter { it.notification.channelId == channel }
        leftover.forEach { manager.cancel(it.id) }
        if (leftover.isNotEmpty()) {
            DiagLog.log("approval", "Cancelled ${leftover.size} stale approval notification(s)")
        }
    }.onFailure { DiagLog.error("approval", "stale approval sweep", it) }
    return approvals
}
