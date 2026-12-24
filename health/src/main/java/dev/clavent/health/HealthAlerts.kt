package dev.clavent.health

import kotlinx.coroutines.flow.Flow

/** The user's own limits for one metric (ADR-0045: set by the user, no defaults). */
data class Limits(
    val low: Double?,
    val high: Double?,
)

object HealthAlerts {
    /**
     * -1 below [Limits.low], 1 above [Limits.high], null inside or with no limit. Compares the first value (the upper
     * number of a blood pressure); a number against the user's line, never a judgement.
     */
    fun breach(
        r: Reading,
        l: Limits,
    ): Int? =
        when {
            l.high != null && r.v1 > l.high -> 1
            l.low != null && r.v1 < l.low -> -1
            else -> null
        }
}

/**
 * Saves through [inner]; a reading past the user's limit calls [onBreach]. A reading that replaces one in the same
 * slot (the morning task ran twice) raises only when it crosses a line the earlier one did not. [danger] looks first: what
 * it speaks about is not said a second time as the user's limit.
 */
class AlertingHealthRepo(
    private val inner: HealthRepo,
    private val prefs: HealthPrefs,
    private val danger: DangerWatch? = null,
    private val onBreach: (Measurement, Int) -> Unit,
) : HealthRepo by inner {
    override suspend fun upsert(m: Measurement): Boolean {
        val limits = prefs.limits(m.metric)
        val side = HealthAlerts.breach(m.reading, limits)
        val minute = m.takenAt / MINUTE_MS * MINUTE_MS
        val before =
            side?.let {
                inner.between(m.metric, minute, minute + MINUTE_MS - 1).firstOrNull { sameSlot(it, m) }
            }
        val replaced = inner.upsert(m)
        val told = runCatching { danger?.saw(m) }.getOrNull() == true
        if (!told && side != null && (before == null || HealthAlerts.breach(before.reading, limits) != side)) {
            runCatching { onBreach(m, side) }
        }
        return replaced
    }

    override suspend fun delete(ids: Collection<Long>) {
        inner.delete(ids)
        danger?.recheck { metric, at -> inner.between(metric, at, at).any { it.judged } }
    }

    override fun changes(): Flow<Long> = inner.changes()
}
