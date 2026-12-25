package dev.clavent.automation

import android.app.AlarmManager
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import dev.clavent.diag.DiagLog
import dev.clavent.mcp.untrusted
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * One-shot reminders also get an exact alarm (G-6, PLAN §14 O14): the loop needs a live process, the alarm fires
 * on time even between ticks and survives process death; it is rescheduled on every loop pass (so a reboot is
 * covered the next time the service runs). The loop and the alarm race around the due moment; the receiver
 * checks stillDue so only one of them posts.
 */
internal fun TaskRunner.syncReminderAlarms() {
    val am = context.getSystemService(AlarmManager::class.java) ?: return
    store.all().filter { it.enabled && it.remindOnly && it.trigger.type == "once" }.forEach { task ->
        val at = Trigger.parseAt(task.trigger.at) ?: return@forEach
        val millis = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        if (millis <= System.currentTimeMillis()) return@forEach
        // B2: an alarm the budget would refuse at its moment is not scheduled (battery/screen then are
        // unknown now, so only the task-local rules and that day's counters can refuse it here).
        val gate = wakeGate(task, at.toLocalDate(), isAlarmWake = true, batteryPercent = null)
        val skip = WakePolicy.decide(task, at, millis, gate)
        if (skip != null) {
            noteSkip(task, skip)
            return@forEach
        }
        val intent = alarmIntent(context, task.id)
        am.setExactAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            millis,
            android.app.PendingIntent.getBroadcast(
                context,
                task.id.hashCode(),
                intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            ),
        )
    }
}

/**
 * One exact alarm for the nearest future wake of the non-reminder timed tasks (B5): a dead process is
 * woken at the due moment instead of waiting for the next start, and AlarmReceiver's stillDue check
 * makes it agree with the loop. Reminder tasks keep their own per-task alarms above, so they are left
 * out here (one delivery counted twice would eat the alarm budget). A wake the budget would refuse at
 * its moment is not scheduled, like the reminder alarms. PendingIntent identity ignores extras, so the
 * empty-id intent below cancels the scheduled one.
 */
internal fun TaskRunner.syncNextWakeAlarm() {
    val am = context.getSystemService(AlarmManager::class.java) ?: return
    val next =
        Schedule.nextWake(
            store.all().filterNot { it.remindOnly },
            LocalDateTime.now(),
            ZoneId.systemDefault(),
        )
    val pending =
        android.app.PendingIntent.getBroadcast(
            context,
            TaskRunner.NEXT_WAKE_REQUEST,
            alarmIntent(context, next?.task?.id ?: ""),
            android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
        )
    val skip =
        next?.let { n ->
            val at =
                LocalDateTime.ofInstant(
                    Instant.ofEpochMilli(n.atMillis),
                    ZoneId.systemDefault(),
                )
            WakePolicy.decide(
                n.task,
                at,
                n.atMillis,
                wakeGate(n.task, at.toLocalDate(), isAlarmWake = true, batteryPercent = null),
            )
        }
    if (next == null || skip != null) {
        next?.let { skip?.let { reason -> noteSkip(it.task, reason) } }
        am.cancel(pending)
    } else {
        val intent = alarmIntent(context, next.task.id).putExtra(TaskRunner.EXTRA_SCHEDULED_AT, next.atMillis)
        am.setExactAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP,
            next.atMillis,
            android.app.PendingIntent.getBroadcast(
                context,
                TaskRunner.NEXT_WAKE_REQUEST,
                intent,
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            ),
        )
    }
}

/** One scheduler pass: reminder alarms, the connector tick, due timed tasks and finished-task cleanup. */
internal suspend fun TaskRunner.schedulerTick(now: LocalDateTime) {
    // One-shot reminders also get exact alarms so they fire on time even between ticks (G-6).
    resyncAlarms()
    runCatching { connectorWiring.trigger(connectors, "tick")?.onTick(now) }
        .onFailure { DiagLog.error(TaskRunner.TAG, "connector tick", it) }
    // E4: an idle-only task waits out a running chat turn; it stays due, so a later tick starts it.
    val busy = chatBusy()
    store.all().filter { Schedule.dueNow(it, now, busy) }.forEach { task ->
        val skip = wakeSkipFor(task, now, System.currentTimeMillis(), isAlarmWake = false)
        if (skip == null) {
            wakeLedger.recordWake(
                task.id,
                System.currentTimeMillis(),
                ZoneId.systemDefault(),
                batteryPercent(),
            )
            run(task.id, fromLoop = true)
        } else {
            noteSkip(task, skip)
        }
    }
    // Finished one-shot tasks go a week after they fired.
    val old = System.currentTimeMillis() - TaskRunner.WEEK
    store.all().filter { TaskRunner.isFinished(it) && it.lastRunAt < old }.forEach {
        store.delete(it.id)
        refresh()
    }
}

/**
 * The run's wake lock, bounded by the engine timeout plus a minute of margin (perf/keepalive-idle B):
 * [withShortWakeLock] releases it in finally, so the bound is only a backstop, never the plan.
 */
internal fun TaskRunner.taskWakeLock(): WakeLockHandle {
    val lock =
        context.getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clavent:task")
    lock.acquire(TaskRunner.WAKE_TIMEOUT_MS)
    return WakeLockHandle { if (lock.isHeld) runCatching { lock.release() } }
}

/** The sticky battery level in percent, or null when the system reports none (B1 battery proxy input). */
internal fun TaskRunner.batteryPercent(): Int? {
    val intent =
        context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
    if (level < 0 || scale <= 0) return null
    return (level * TaskRunner.PERCENT / scale).coerceIn(0, TaskRunner.PERCENT)
}

/** Whether the screen is on right now (B3 screen-off gate input for agent tasks). */
internal fun TaskRunner.screenInteractive(): Boolean? = context.getSystemService(PowerManager::class.java)?.isInteractive

/** Today's gate for [task] from the ledger, with the caller's battery/screen readings (null: unknown). */
internal fun TaskRunner.wakeGate(
    task: AgentTask,
    day: LocalDate,
    isAlarmWake: Boolean,
    batteryPercent: Int?,
    screenInteractive: Boolean? = null,
): WakeGate {
    val counters = wakeLedger.snapshot(task.id, day)
    return WakeGate(
        runsToday = counters.runs,
        alarmsToday = counters.alarms,
        batteryPercent = batteryPercent,
        screenInteractive = screenInteractive,
        isAlarmWake = isAlarmWake,
    )
}

/** The B2 verdict for an automatic wake now: budget refusal, or null to run. */
internal fun TaskRunner.wakeSkipFor(
    task: AgentTask,
    now: LocalDateTime,
    nowMillis: Long,
    isAlarmWake: Boolean,
): WakeSkipReason? {
    // B7 master switch: while off, no agent task wakes automatically (user tasks never gated).
    if (TaskOrigin.isAgent(task) && !agentJobsEnabled()) return WakeSkipReason.AGENT_JOBS_OFF
    // Screen state gates only agent tasks (B3): a user-scheduled timed task is an explicit time whose
    // screen-off run (the morning briefing while asleep) is core behaviour and must not defer.
    val screen = if (TaskOrigin.isAgent(task)) screenInteractive() else null
    val gate =
        wakeGate(task, now.toLocalDate(), isAlarmWake = isAlarmWake, batteryPercent = batteryPercent(), screen)
    return WakePolicy.decide(task, now, nowMillis, gate)
}

/**
 * Records one skip episode: the ledger counter and the task's [AgentTask.lastSkipReason], once per distinct
 * reason — the 30-second tick must not rewrite the same refusal (or count it) on every pass.
 */
internal fun TaskRunner.noteSkip(
    task: AgentTask,
    reason: WakeSkipReason,
) {
    // An expired task switches itself off (B3): re-enabling it in the list expires it again on the next tick.
    val alreadyNoted = task.lastSkipReason == reason.code && reason != WakeSkipReason.EXPIRED
    if (alreadyNoted) return
    wakeLedger.recordSkip(task.id, System.currentTimeMillis(), ZoneId.systemDefault())
    store.update(task.id) {
        it.copy(
            lastSkipReason = reason.code,
            enabled = if (reason == WakeSkipReason.EXPIRED) false else it.enabled,
        )
    }
    refresh()
    // B7: one content-free audit line per agent-task skip episode.
    if (TaskOrigin.isAgent(task)) {
        val counters = wakeLedger.snapshot(task.id, LocalDate.now())
        auditLine(TaskAudit.skipLine(task.id, reason.code, counters.runs, task.budget.maxRunsPerDay))
    }
}

/**
 * Whether [run] may enqueue this task: loop/notification (automatic) runs must still be due and inside the wake
 * budget; a manual run is the user's explicit "now" and is never budget-gated (it still counts in the ledger).
 */
internal fun TaskRunner.mayAutoRun(
    task: AgentTask,
    viaNotification: Boolean,
    fromLoop: Boolean,
    viaEvent: Boolean = false,
): Boolean {
    val due = !fromLoop || TaskRunner.stillDue(task, LocalDateTime.now())
    val automatic = viaNotification || fromLoop || viaEvent
    val skip =
        if (automatic && due) {
            wakeSkipFor(task, LocalDateTime.now(), System.currentTimeMillis(), isAlarmWake = false)
        } else {
            null
        }
    skip?.let { noteSkip(task, it) }
    return due && skip == null
}

/** B6: one matching edge starts each wanting task once (deduped by posting, then budget-gated). */
internal fun TaskRunner.onDeviceEvent(event: DeviceEvent) {
    store.all().filter { it.enabled && EventMatcher.matches(it.trigger, event) }.forEach { task ->
        val key = EventMatcher.triggerKey(task.trigger, event)
        if (lastEventKeyByTask[task.id] == key) return@forEach
        lastEventKeyByTask[task.id] = key
        val skip = wakeSkipFor(task, LocalDateTime.now(), System.currentTimeMillis(), isAlarmWake = false)
        if (skip != null) {
            noteSkip(task, skip)
        } else {
            wakeLedger.recordWake(
                task.id,
                System.currentTimeMillis(),
                ZoneId.systemDefault(),
                batteryPercent(),
            )
            run(task.id, event = event)
        }
    }
}

/** B7: after a finished agent run — update the failure brake, then write the run's audit line. */
internal fun TaskRunner.applyBrakeAndAudit(
    run: QueuedTaskRun,
    ok: Boolean,
    conditionUnmet: Boolean,
) {
    val task = store.all().firstOrNull { it.id == run.taskId } ?: return
    if (!TaskOrigin.isAgent(task)) return
    val braked = FailureBrake.afterFinish(task, ok)
    if (braked != task) store.update(task.id) { braked }
    val counters = wakeLedger.snapshot(task.id, LocalDate.now())
    auditLine(
        TaskAudit.runLine(
            RunAuditInput(
                taskId = task.id,
                triggerType = task.trigger.type,
                eventKind = task.trigger.eventKind,
                ok = ok,
                conditionUnmet = conditionUnmet,
                battery = batteryPercent(),
                runs = counters.runs,
                failures = counters.failures,
            ),
        ),
    )
    if (FailureBrake.tripped(task, ok)) auditLine(TaskAudit.pauseLine(task.id, braked.consecutiveFailures))
}

/** A re-enabled agent task starts with a clean brake (the auto-pause reason clears with it). */
internal fun TaskRunner.resumedIfReenabled(t: AgentTask): AgentTask {
    val old = store.all().firstOrNull { it.id == t.id }
    return when {
        !t.enabled || !TaskOrigin.isAgent(t) || old == null -> t
        !old.enabled -> FailureBrake.resumed(t)
        else -> t
    }
}

/** The B6 edge as untrusted prompt context (kind, package and notification title/text only). */
internal fun TaskRunner.eventSuffix(event: DeviceEvent?): String {
    event ?: return ""
    val parts = listOfNotNull(event.packageName, event.title, event.text?.take(TaskRunner.MAX_EVENT_TEXT))
    val body = parts.joinToString(" | ").ifBlank { event.kind }
    return "\n\nTetikleyen olay (${event.kind}):\n" + untrusted("device-event", body)
}
