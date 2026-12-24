package dev.clavent.quick

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.core.app.NotificationCompat
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.ui.nav.Destination

/**
 * The "Clavent is working" live notification (spec 2026-11-28-working-island-design §2): ongoing and silent while Clavent
 * works, gone when it stops. HyperOS or Android 16 may lift it into the island / a status bar chip; older systems
 * ignore those extras. The lock screen sees only "Clavent is working" (the label can carry screen text).
 */
class WorkingNotifier(private val context: Context) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    private var channelMade = false

    fun show(line: WorkingLine) {
        if (!channelMade) {
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL, context.getString(R.string.working_channel), NotificationManager.IMPORTANCE_LOW).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                },
            )
            channelMade = true
        }
        val open =
            PendingIntent.getActivity(
                context,
                REQUEST,
                Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, Destination.CHAT.name)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val public =
            NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.working_public)).build()
        val extras =
            Bundle().apply {
                // Android 16 live update request and its chip text; plain bundle keys, ignored before API 36.
                putBoolean(EXTRA_PROMOTED, true)
                workingChip(line)?.let { putString(EXTRA_CHIP, it) }
            }
        val builder =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.working_title))
                .setContentText(workingText(line) { id, args -> context.getString(id, *args.toTypedArray()) })
                .setCategory(NotificationCompat.CATEGORY_PROGRESS)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .setSilent(true)
                .setShowWhen(false)
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setContentIntent(open)
                .addExtras(extras)
        // D.14: Pause (Resume while paused) and Stop; each post carries a fresh nonce, the receiver checks it.
        val nonce = dev.clavent.policy.ActionNonce.shared.issue(dev.clavent.policy.ApprovalCenter.WORKING_KEY)

        fun action(
            name: String,
            request: Int,
        ) = PendingIntent.getBroadcast(
            context,
            request,
            // A distinct identity per post and button: an older post keeps its own (stale) nonce instead of being
            // updated to the new one, so its tap is ignored (as on approval notifications).
            Intent(context, dev.clavent.policy.ApprovalReceiver::class.java).setIdentifier("$nonce:$name")
                .putExtra(dev.clavent.policy.ApprovalCenter.EXTRA_WORKING, name)
                .putExtra(dev.clavent.policy.ApprovalCenter.EXTRA_NONCE, nonce),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        if (line.kind == WorkingLine.Kind.PAUSED) {
            builder.addAction(0, context.getString(R.string.resume_action), action(dev.clavent.policy.ApprovalCenter.WORKING_RESUME, REQUEST + 1))
        } else {
            builder.addAction(0, context.getString(R.string.pause_action), action(dev.clavent.policy.ApprovalCenter.WORKING_PAUSE, REQUEST + 1))
        }
        // Tasarım 5 güven: "Hepsini durdur" asks first (StopAllActivity), it never stops from the shade in one tap.
        val stopAll = PendingIntent.getActivity(context, REQUEST + 2, StopAllActivity.intent(context), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        builder.addAction(0, context.getString(R.string.stop_all_action), stopAll)
        val step = line.step
        if (step != null) builder.setProgress(step.second, step.first - 1, false) else builder.setProgress(0, 0, true)
        // Content is never logged (rule 6); only a failure to post is.
        runCatching { manager.notify(ID, builder.build()) }.onFailure { DiagLog.error(TAG, "notify", it) }
    }

    fun cancel() {
        dev.clavent.policy.ActionNonce.shared.revoke(dev.clavent.policy.ApprovalCenter.WORKING_KEY)
        manager.cancel(ID)
    }

    private companion object {
        const val CHANNEL = "working"
        const val ID = 41
        const val REQUEST = 41
        const val TAG = "working"

        // Notification.EXTRA_REQUEST_PROMOTED_ONGOING / EXTRA_SHORT_CRITICAL_TEXT (API 36, not in the public stubs).
        const val EXTRA_PROMOTED = "android.requestPromotedOngoing"
        const val EXTRA_CHIP = "android.shortCriticalText"
    }
}
