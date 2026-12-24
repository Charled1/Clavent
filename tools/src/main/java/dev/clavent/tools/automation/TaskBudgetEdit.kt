package dev.clavent.tools.automation

import dev.clavent.automation.Trigger
import dev.clavent.automation.WakeBudget
import dev.clavent.mcp.Args
import java.time.ZoneId

/** The budget/expiry keys task_update accepts (B4); also part of [TASK_UPDATE_KEYS]. */
val BUDGET_ARG_KEYS =
    setOf(
        "max_runs_per_day",
        "max_alarms_per_day",
        "min_gap_minutes",
        "quiet_from",
        "quiet_to",
        "battery_floor",
        "allow_screen_off",
        "expires_at",
    )

/** Every key task_update accepts: the plain task fields plus the B4 budget/expiry fields. */
val TASK_UPDATE_KEYS =
    setOf(
        "id",
        "name",
        "prompt",
        "trigger",
        "time",
        "minutes",
        "packageName",
        "contains",
        "at",
        "days",
        "event_kind",
        "condition",
        "allowed_tools",
        "deliver",
    ) + BUDGET_ARG_KEYS

private const val COUNT_MIN = 0
private const val COUNT_MAX = 9999
private const val PERCENT_MAX = 100
private val HM = Regex("([01]?\\d|2[0-3]):[0-5]\\d")

/**
 * The budget and expiry [args] gives over [base]/[baseExpiresAt] (omitted fields stay, an empty quiet end or
 * expiry clears it); fails with the field to fix, like a bad trigger.
 */
fun budgetEdit(
    base: WakeBudget,
    baseExpiresAt: Long?,
    args: Args,
    zone: ZoneId = ZoneId.systemDefault(),
): Result<Pair<WakeBudget, Long?>> =
    runCatching {
        WakeBudget(
            maxRunsPerDay = count(args, "max_runs_per_day", base.maxRunsPerDay, COUNT_MIN, COUNT_MAX),
            maxAlarmsPerDay = count(args, "max_alarms_per_day", base.maxAlarmsPerDay, COUNT_MIN, COUNT_MAX),
            minGapMinutes = count(args, "min_gap_minutes", base.minGapMinutes, COUNT_MIN, COUNT_MAX),
            quietFrom = quietEnd(args, "quiet_from", base.quietFrom),
            quietTo = quietEnd(args, "quiet_to", base.quietTo),
            batteryFloor = count(args, "battery_floor", base.batteryFloor, COUNT_MIN, PERCENT_MAX),
            allowScreenOff = args.bool("allow_screen_off") ?: base.allowScreenOff,
        ) to expiryEdit(args, baseExpiresAt, zone)
    }.fold({ Result.success(it) }, { Result.failure(it) })

private fun count(
    args: Args,
    name: String,
    fallback: Int,
    min: Int,
    max: Int,
): Int {
    val value = args.int(name) ?: return fallback
    require(value in min..max) { "$name must be between $min and $max" }
    return value
}

private fun quietEnd(
    args: Args,
    name: String,
    fallback: String?,
): String? {
    val raw = args.str(name)
    return when {
        raw == null -> fallback
        raw.isBlank() -> null
        HM.matches(raw.trim()) -> raw.trim()
        else -> throw IllegalArgumentException("$name must be HH:mm or empty")
    }
}

private fun expiryEdit(
    args: Args,
    fallback: Long?,
    zone: ZoneId,
): Long? {
    val raw = args.str("expires_at")
    return when {
        raw == null -> fallback
        raw.isBlank() -> null
        else ->
            Trigger.parseAt(raw)?.atZone(zone)?.toInstant()?.toEpochMilli()
                ?: throw IllegalArgumentException("expires_at must be yyyy-MM-dd HH:mm or empty")
    }
}
