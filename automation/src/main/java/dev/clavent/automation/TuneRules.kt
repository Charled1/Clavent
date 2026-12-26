package dev.clavent.automation

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

/** One loosening change a task update would make, for the approval card ("old -> new"). */
data class TuneChange(
    val field: String,
    val oldValue: String,
    val newValue: String,
) {
    override fun toString(): String = "$field: $oldValue → $newValue"
}

/**
 * B4 pure tuning rules ("daralt serbest / genişlet kart"): an agent may tighten its own task's wake budget or
 * schedule freely (fewer runs, a longer gap, an earlier expiry), but loosening needs the approval card.
 * A change widens when a daily cap grows, the minimum gap or an interval shrinks, the battery floor drops,
 * screen-off wakes become allowed, a once-quiet minute stops being quiet, the expiry moves later (including
 * renewing an expired task), or the trigger changes in any way other than a longer interval. The rules are
 * origin-agnostic on purpose: the budget only gates agent tasks, but an agent loosening a user task's stored
 * limits still asks first.
 */
object TuneRules {
    private const val MINUTES_PER_DAY = 1440
    private const val NEVER = "never"
    private val DAY_START: LocalDateTime = LocalDateTime.of(LocalDate.ofEpochDay(0), LocalTime.MIDNIGHT)

    /** Every loosening change from [old] to [new]; empty when the update only tightens (or changes nothing). */
    fun wideningChanges(
        old: AgentTask,
        new: AgentTask,
    ): List<TuneChange> =
        mutableListOf<TuneChange>()
            .apply {
                triggerChange(old.trigger, new.trigger)?.let { add(it) }
                addAll(budgetChanges(old.budget, new.budget))
                expiryChange(old.expiresAt, new.expiresAt)?.let { add(it) }
            }

    fun widens(
        old: AgentTask,
        new: AgentTask,
    ): Boolean = wideningChanges(old, new).isNotEmpty()

    private fun triggerChange(
        old: Trigger,
        new: Trigger,
    ): TuneChange? =
        when {
            old == new -> null
            intervalOnly(old, new) ->
                if ((new.minutes ?: 0) < (old.minutes ?: 0)) {
                    numChange("trigger.minutes", old.minutes ?: 0, new.minutes ?: 0)
                } else {
                    null
                }
            else -> TuneChange("trigger", describe(old), describe(new))
        }

    private fun intervalOnly(
        old: Trigger,
        new: Trigger,
    ): Boolean =
        old.type == "interval" && new.type == "interval" && old.minutes != null && new.minutes != null &&
            old.minutes != new.minutes && old.time == new.time && old.packageName == new.packageName &&
            old.contains == new.contains && old.at == new.at && old.days == new.days && old.eventKind == new.eventKind

    private fun budgetChanges(
        old: WakeBudget,
        new: WakeBudget,
    ): List<TuneChange> {
        val changes = mutableListOf<TuneChange>()
        if (new.maxRunsPerDay > old.maxRunsPerDay) {
            changes += numChange("budget.maxRunsPerDay", old.maxRunsPerDay, new.maxRunsPerDay)
        }
        if (new.maxAlarmsPerDay > old.maxAlarmsPerDay) {
            changes += numChange("budget.maxAlarmsPerDay", old.maxAlarmsPerDay, new.maxAlarmsPerDay)
        }
        if (new.minGapMinutes < old.minGapMinutes) {
            changes += numChange("budget.minGapMinutes", old.minGapMinutes, new.minGapMinutes)
        }
        if (new.batteryFloor < old.batteryFloor) {
            changes += numChange("budget.batteryFloor", old.batteryFloor, new.batteryFloor)
        }
        if (!old.allowScreenOff && new.allowScreenOff) {
            changes += TuneChange("budget.allowScreenOff", old.allowScreenOff.toString(), new.allowScreenOff.toString())
        }
        if (quietWidens(old, new)) {
            changes += TuneChange("budget.quiet", quietText(old), quietText(new))
        }
        return changes
    }

    private fun numChange(
        field: String,
        old: Int,
        new: Int,
    ): TuneChange = TuneChange(field, old.toString(), new.toString())

    /** True when some minute was quiet under [old] and is no longer quiet under [new]. */
    private fun quietWidens(
        old: WakeBudget,
        new: WakeBudget,
    ): Boolean =
        (old.quietFrom != new.quietFrom || old.quietTo != new.quietTo) &&
            (0 until MINUTES_PER_DAY).any { minute ->
                AgentTask.inQuietHours(DAY_START.plusMinutes(minute.toLong()), old.quietFrom, old.quietTo) &&
                    !AgentTask.inQuietHours(DAY_START.plusMinutes(minute.toLong()), new.quietFrom, new.quietTo)
            }

    private fun quietText(budget: WakeBudget): String =
        if (budget.quietFrom == null && budget.quietTo == null) {
            NEVER
        } else {
            "${budget.quietFrom ?: "-"}-${budget.quietTo ?: "-"}"
        }

    private fun expiryChange(
        old: Long?,
        new: Long?,
    ): TuneChange? {
        val oldText = old?.let { Instant.ofEpochMilli(it).toString() } ?: NEVER
        val newText = new?.let { Instant.ofEpochMilli(it).toString() } ?: NEVER
        return when {
            old == new -> null
            old != null && (new == null || new > old) -> TuneChange("expiresAt", oldText, newText)
            else -> null
        }
    }

    private fun describe(trigger: Trigger): String =
        listOfNotNull(
            trigger.type,
            trigger.time,
            trigger.minutes?.let { "${it}m" },
            trigger.eventKind?.let { "event:$it" },
            trigger.at,
            trigger.days?.joinToString(","),
        ).joinToString(" ")
}
