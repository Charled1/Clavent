package dev.clavent.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.clavent.ClaventApp
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Fires a one-shot reminder notification on time (G-6): the TaskRunner loop only ticks while the process lives,
 * this does not. Not exported; only the alarm PendingIntent can reach it. The loop and the alarm race around the
 * due moment — the stillDue check makes exactly one of them post.
 */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        val app = context.applicationContext as? ClaventApp ?: return
        if (app.startupFailure.value != null) return
        val id = intent.getStringExtra(EXTRA_TASK) ?: return
        val task = app.tasks.store.all().firstOrNull { it.id == id } ?: return
        val fromAlarm = intent.getLongExtra(TaskRunner.EXTRA_SCHEDULED_AT, -1L).takeIf { it > 0 }
        val parsedAt =
            Trigger.parseAt(task.trigger.at)?.atZone(ZoneId.systemDefault())?.toInstant()?.toEpochMilli()
        val scheduledAt = fromAlarm ?: parsedAt
        val delayMs = scheduledAt?.let { (System.currentTimeMillis() - it).coerceAtLeast(0) }
        val skip = app.tasks.onAlarmDelivered(task, delayMs, System.currentTimeMillis())
        if (skip != null) return
        if (!TaskRunner.stillDue(task, LocalDateTime.now())) return
        app.tasks.start()
        app.tasks.run(id, fromLoop = true)
    }

    companion object {
        const val EXTRA_TASK = "taskId"
    }
}
