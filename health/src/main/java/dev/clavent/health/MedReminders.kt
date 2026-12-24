package dev.clavent.health

import java.time.ZoneId

/** One dose: which medicine, at which time. */
data class DoseKey(
    val medId: Long,
    val dueAt: Long,
) {
    /** Stable per dose, so a refresh replaces its notification instead of adding one. */
    fun notificationId(): Int = 0x48000000 xor (31 * medId.hashCode() + (dueAt / 60_000L).hashCode())
}

/** ADR-0045 slice 2: which reminders show and when the alarm wakes. Pure, so the receiver stays thin. */
object MedReminders {
    /** Doses due and unanswered for less than two hours, minus the ones snoozed past [now]; oldest first. */
    fun showing(
        meds: List<Med>,
        logs: List<DoseLog>,
        snoozed: Map<DoseKey, Long>,
        now: Long,
        zone: ZoneId,
    ): List<DoseKey> =
        meds
            .flatMap { m -> MedSchedule.dues(m, now - MedSchedule.MISSED_AFTER_MS, now + 1, zone).map { DoseKey(m.id, it) } }
            .filter { MedSchedule.state(it.medId, it.dueAt, logs, now) == DoseState.DUE && (snoozed[it] ?: 0L) <= now }
            .sortedBy { it.dueAt }

    /**
     * The first moment something changes: the next dose, a snooze that ends while its dose is still open, or a shown
     * dose's two-hour cutoff (it leaves the shade then). Null when nothing will ever be due.
     */
    fun nextWake(
        meds: List<Med>,
        logs: List<DoseLog>,
        snoozed: Map<DoseKey, Long>,
        now: Long,
        zone: ZoneId,
    ): Long? {
        val next = MedSchedule.next(meds, now + 1, zone)?.second
        val snoozeEnds = snoozed.filter { (k, until) -> until > now && until <= k.dueAt + MedSchedule.MISSED_AFTER_MS }.values
        val cutoffs = showing(meds, logs, snoozed, now, zone).map { it.dueAt + MedSchedule.MISSED_AFTER_MS + 1 }
        return (listOfNotNull(next) + snoozeEnds + cutoffs).minOrNull()
    }

    /** Snoozes whose dose is past its two-hour window are dropped. */
    fun prune(
        snoozed: Map<DoseKey, Long>,
        now: Long,
    ): Map<DoseKey, Long> = snoozed.filterKeys { it.dueAt + MedSchedule.MISSED_AFTER_MS >= now }
}
