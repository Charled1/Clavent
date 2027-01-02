package dev.clavent.approval

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.notify.QuietHours
import dev.clavent.policy.ApprovalCenter
import dev.clavent.policy.ApprovalHost
import dev.clavent.policy.ApprovalHosts
import dev.clavent.policy.WorkMode
import kotlinx.coroutines.launch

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
    app.scope.launch { approvals.expired.collect { ex -> ex?.let { leaveForMorning(app, it) } } }
    return approvals
}

/** Nobody answers at night: the step was not taken, and a word about it lies there, without a sound, until the morning. */
private fun leaveForMorning(
    app: ClaventApp,
    ex: ApprovalCenter.Expired,
) {
    if (!QuietHours.active(app.getSharedPreferences(QuietHours.PREFS, Context.MODE_PRIVATE))) return
    val open =
        PendingIntent.getActivity(
            app,
            ex.id,
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE,
        )
    val note =
        NotificationCompat.Builder(app, NIGHT_CHANNEL).setSmallIcon(R.drawable.ic_stat_clavent)
            .setContentTitle(app.getString(R.string.night_ask_title)).setContentText(app.getString(R.string.night_ask_text, ex.title))
            .setStyle(NotificationCompat.BigTextStyle().bigText(app.getString(R.string.night_ask_text, ex.title)))
            .setVisibility(NotificationCompat.VISIBILITY_PRIVATE).setSilent(true).setAutoCancel(true).setContentIntent(open).build()
    runCatching { app.getSystemService(NotificationManager::class.java).notify("gece", ex.id, note) }
        .onFailure { DiagLog.error("approval", "night note", it) }
}

private const val NIGHT_CHANNEL = "tasks"
