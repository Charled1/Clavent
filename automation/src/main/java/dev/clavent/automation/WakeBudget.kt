package dev.clavent.automation

import kotlinx.serialization.Serializable
import java.time.LocalDateTime

/** B3: who created a task. "agent" tasks are listed separately, badged and expire by default. */
object TaskOrigin {
    const val USER = "user"
    const val AGENT = "agent"

    /** Days an agent-created task lives before it switches itself off (spec B.4). */
    const val AGENT_EXPIRY_DAYS = 7

    fun isAgent(task: AgentTask): Boolean = task.origin == AGENT
}

/**
 * B2 per-task wake budget (spec B.3, agent tasks only): how often a scheduled task may wake the phone each day,
 * the minimum gap between runs, an optional quiet window, a battery floor and whether screen-off wakes are
 * allowed. Counters live in the wake ledger ([WakeLedger]); this class is only the limits, enforced by [WakePolicy].
 */
@Serializable
data class WakeBudget(
    /** Automatic runs per local day. */
    val maxRunsPerDay: Int = DEFAULT_MAX_RUNS_PER_DAY,
    /** Alarm-delivered wakes per local day (only alarm wakes count against this). */
    val maxAlarmsPerDay: Int = DEFAULT_MAX_ALARMS_PER_DAY,
    /** Minimum minutes between two runs of this task. */
    val minGapMinutes: Int = DEFAULT_MIN_GAP_MINUTES,
    /** Quiet window start "HH:mm"; both ends set and different, or there is no quiet window. */
    val quietFrom: String? = null,
    /** Quiet window end "HH:mm" (exclusive); may be earlier than [quietFrom] (window crosses midnight). */
    val quietTo: String? = null,
    /** Below this battery percent an automatic wake is deferred. */
    val batteryFloor: Int = DEFAULT_BATTERY_FLOOR,
    /** Whether an automatic wake may run while the screen is off. */
    val allowScreenOff: Boolean = false,
) {
    companion object {
        const val DEFAULT_MAX_RUNS_PER_DAY = 12
        const val DEFAULT_MAX_ALARMS_PER_DAY = 6
        const val DEFAULT_MIN_GAP_MINUTES = 15
        const val DEFAULT_BATTERY_FLOOR = 20
    }
}

/** Why an automatic wake was refused; [code] is the stable value stored in `AgentTask.lastSkipReason`. */
enum class WakeSkipReason(
    val code: String,
) {
    RUNS("budget_runs"),
    ALARMS("budget_alarms"),
    MIN_GAP("min_gap"),
    QUIET("quiet"),
    BATTERY("battery"),
    SCREEN_OFF("screen_off"),
    EXPIRED("expired"),
    AGENT_JOBS_OFF("agent_jobs_off"),
    AUTO_PAUSED("auto_paused"),
    ;

    companion object {
        fun fromCode(code: String?): WakeSkipReason? = entries.firstOrNull { it.code == code }
    }
}

/**
 * What the caller knows about today when asking [WakePolicy]: the ledger counters for the task's day plus optional
 * battery/screen readings. A null reading means "unknown here" and that gate does not apply.
 */
data class WakeGate(
    val runsToday: Int = 0,
    val alarmsToday: Int = 0,
    val batteryPercent: Int? = null,
    val screenInteractive: Boolean? = null,
    val isAlarmWake: Boolean = false,
)

/**
 * B2 pure policy: given a task, the moment and today's counters, should an automatic wake run or be skipped (and
 * why)? Manual "run now" never asks this. Only agent-created tasks are gated: user tasks (including legacy tasks
 * decoded with the default origin) keep their exact pre-B2 behaviour and are only counted in the ledger. Gate
 * order for agent tasks: expiry, quiet hours, battery floor, screen-off, minimum gap, daily alarm/run budgets.
 */
object WakePolicy {
    fun decide(
        task: AgentTask,
        now: LocalDateTime,
        nowMillis: Long,
        gate: WakeGate,
    ): WakeSkipReason? {
        if (!TaskOrigin.isAgent(task)) return null
        return earlySkip(task, now, nowMillis, gate) ?: lateSkip(task, nowMillis, gate)
    }

    /** The state gates, in precedence order: expiry, quiet hours, battery floor, screen-off. */
    private fun earlySkip(
        task: AgentTask,
        now: LocalDateTime,
        nowMillis: Long,
        gate: WakeGate,
    ): WakeSkipReason? {
        val budget = task.budget
        val battery = gate.batteryPercent
        val expiresAt = task.expiresAt
        val expired = expiresAt != null && nowMillis >= expiresAt
        return when {
            expired -> WakeSkipReason.EXPIRED
            AgentTask.inQuietHours(now, budget.quietFrom, budget.quietTo) -> WakeSkipReason.QUIET
            battery != null && battery < budget.batteryFloor.coerceIn(MIN_PERCENT, MAX_PERCENT) ->
                WakeSkipReason.BATTERY
            gate.screenInteractive == false && !budget.allowScreenOff -> WakeSkipReason.SCREEN_OFF
            else -> null
        }
    }

    /** The counter gates, in precedence order: minimum gap, daily alarm budget, daily run budget. */
    private fun lateSkip(
        task: AgentTask,
        nowMillis: Long,
        gate: WakeGate,
    ): WakeSkipReason? {
        val budget = task.budget
        val gapMs = budget.minGapMinutes.coerceAtLeast(0).toLong() * MILLIS_PER_MINUTE
        return when {
            gapMs > 0 && task.lastRunAt > 0 && nowMillis - task.lastRunAt < gapMs -> WakeSkipReason.MIN_GAP
            gate.isAlarmWake && gate.alarmsToday >= budget.maxAlarmsPerDay.coerceAtLeast(0) ->
                WakeSkipReason.ALARMS
            gate.runsToday >= budget.maxRunsPerDay.coerceAtLeast(0) -> WakeSkipReason.RUNS
            else -> null
        }
    }

    private const val MIN_PERCENT = 0
    private const val MAX_PERCENT = 100
    private const val MILLIS_PER_MINUTE = 60_000L
}
