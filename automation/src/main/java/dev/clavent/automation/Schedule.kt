package dev.clavent.automation

import java.time.LocalDateTime
import java.time.ZoneId

/** The nearest future wake (B5): the task to run and when, in epoch milliseconds. */
data class NextWake(
    val task: AgentTask,
    val atMillis: Long,
)

/** E4 scheduling decisions (spec 2026-11-28-task-editor-design); B2 adds the wake-budget gate. */
object Schedule {
    private val INTERVALS = listOf(15, 30, 60, 120, 360, 720)

    private val TIMED_TRIGGERS = setOf("once", "daily", "weekly", "interval")

    /**
     * Whether the scheduler tick must run at all (perf/keepalive-idle): only an enabled timed trigger needs
     * it. Manual and notification tasks arrive through their own paths, so with none of these the runner
     * sleeps until the task list changes instead of waking every 30 seconds.
     */
    fun hasScheduledWork(tasks: List<AgentTask>): Boolean = tasks.any { it.enabled && it.trigger.type in TIMED_TRIGGERS }

    /** Whether [t] is due and wanted right now, before the B2 wake budget is consulted. */
    fun dueNow(
        t: AgentTask,
        now: LocalDateTime,
        chatBusy: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Boolean = t.enabled && t.trigger.isDue(now, t.lastRunAt, zone, t.since) && !(t.idleOnly && chatBusy)

    /**
     * Whether the loop starts [t] now: due, enabled, not held by an idle-only chat turn, and allowed by the
     * wake budget under [gate] (today's ledger counters). The default gate knows no counters, battery or
     * screen state, so only the task-local budget rules (quiet window, minimum gap) can refuse.
     */
    fun shouldStart(
        t: AgentTask,
        now: LocalDateTime,
        chatBusy: Boolean,
        zone: ZoneId = ZoneId.systemDefault(),
        gate: WakeGate = WakeGate(),
    ): Boolean {
        if (!dueNow(t, now, chatBusy, zone)) return false
        val nowMillis = now.atZone(zone).toInstant().toEpochMilli()
        return WakePolicy.decide(t, now, nowMillis, gate) == null
    }

    /** The editor's interval chips in minutes; a saved value not in the list stays as its own chip. */
    fun intervalChoices(current: Int?): List<Int> = (INTERVALS + listOfNotNull(current?.takeIf { it >= 5 })).distinct().sorted()

    private const val MIN_DAY = 1
    private const val MAX_DAY = 7
    private const val DAYS_AHEAD = 7
    private const val MIN_INTERVAL_MINUTES = 5
    private const val MAX_HOUR = 23
    private const val MAX_MINUTE = 59
    private const val HM_PARTS = 2
    private const val MILLIS_PER_MINUTE = 60_000L
    private val ALL_DAYS: Set<Int> = (MIN_DAY..MAX_DAY).toSet()

    /**
     * The single nearest wake strictly after [now] over the enabled timed tasks (B5): the moment an exact
     * alarm should fire when the process is dead. Tasks already due are left to the scheduler loop (a wake
     * at "now" would busy-loop a budget-refused task); the agent minimum gap pushes a wake out and an
     * expired agent task never wakes, while a user task's stored budget/expiry stay inert, as in WakePolicy.
     */
    fun nextWake(
        tasks: List<AgentTask>,
        now: LocalDateTime,
        zone: ZoneId = ZoneId.systemDefault(),
    ): NextWake? {
        val nowMillis = now.atZone(zone).toInstant().toEpochMilli()
        return tasks
            .mapNotNull { t ->
                val scheduled =
                    if (!t.enabled) {
                        null
                    } else {
                        when (t.trigger.type) {
                            "once" -> onceCandidate(t, zone)
                            "daily" -> clockCandidate(t.trigger.time, ALL_DAYS, now, zone)
                            "weekly" -> clockCandidate(t.trigger.time, t.trigger.days.orEmpty().toSet(), now, zone)
                            "interval" -> intervalCandidate(t)
                            else -> null
                        }
                    }
                scheduled?.let { adjustedCandidate(t, it, nowMillis) }?.let { NextWake(t, it) }
            }.minByOrNull { it.atMillis }
    }

    private fun onceCandidate(
        t: AgentTask,
        zone: ZoneId,
    ): Long? =
        if (t.enabled && t.lastRunAt == 0L) {
            Trigger.parseAt(t.trigger.at)?.atZone(zone)?.toInstant()?.toEpochMilli()
        } else {
            null
        }

    private fun intervalCandidate(t: AgentTask): Long? {
        val minutes = t.trigger.minutes?.takeIf { it >= MIN_INTERVAL_MINUTES }
        return if (t.enabled && minutes != null && t.lastRunAt > 0L) {
            t.lastRunAt + minutes * MILLIS_PER_MINUTE
        } else {
            null
        }
    }

    /** The next clock time strictly after [now] whose weekday is in [days] (daily passes every day). */
    private fun clockCandidate(
        time: String?,
        days: Set<Int>,
        now: LocalDateTime,
        zone: ZoneId,
    ): Long? {
        val hm = parseHm(time)
        val daySet = days.filter { it in MIN_DAY..MAX_DAY }.toSet()
        return if (hm == null || daySet.isEmpty()) {
            null
        } else {
            (0..DAYS_AHEAD).firstNotNullOfOrNull { offset ->
                val date = now.toLocalDate().plusDays(offset.toLong())
                val at = date.atTime(hm.first, hm.second)
                if (at.isAfter(now) && date.dayOfWeek.value in daySet) {
                    at.atZone(zone).toInstant().toEpochMilli()
                } else {
                    null
                }
            }
        }
    }

    private fun parseHm(time: String?): Pair<Int, Int>? {
        val parts = time?.split(":")?.mapNotNull { it.toIntOrNull() }
        return parts?.takeIf { it.size == HM_PARTS }?.let { (hour, minute) ->
            if (hour in 0..MAX_HOUR && minute in 0..MAX_MINUTE) hour to minute else null
        }
    }

    /** The agent-only wake adjustments (B5): the minimum gap, then expiry; a past result means no alarm. */
    private fun adjustedCandidate(
        t: AgentTask,
        scheduled: Long,
        nowMillis: Long,
    ): Long? {
        val agent = TaskOrigin.isAgent(t)
        val gapped =
            if (agent && t.lastRunAt > 0L && t.budget.minGapMinutes > 0) {
                maxOf(scheduled, t.lastRunAt + t.budget.minGapMinutes * MILLIS_PER_MINUTE)
            } else {
                scheduled
            }
        return when {
            gapped <= nowMillis -> null
            agent && gapped >= (t.expiresAt ?: Long.MAX_VALUE) -> null
            else -> gapped
        }
    }
}
