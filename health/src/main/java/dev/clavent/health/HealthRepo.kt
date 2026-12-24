package dev.clavent.health

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow

/** Where readings live (ADR-0045): Room with field encryption on the phone, in memory in tests. */
interface HealthRepo {
    /**
     * Saves [m]. A reading of the same metric, in the same minute and from the same source replaces the earlier one
     * (the morning task may run twice). Returns true when it replaced one.
     */
    suspend fun upsert(m: Measurement): Boolean

    /** Readings of [metric] with takenAt in [from, to], oldest first. */
    suspend fun between(
        metric: HealthMetric,
        from: Long,
        to: Long,
    ): List<Measurement>

    suspend fun latest(metric: HealthMetric): Measurement?

    /** Removes the readings with these ids (health_delete, after the user's yes). */
    suspend fun delete(ids: Collection<Long>)

    /** Ticks on every change (the screen refreshes). */
    fun changes(): Flow<Long>
}

const val MINUTE_MS = 60_000L

/** Same metric, same minute, same source: one reading. */
fun sameSlot(
    a: Measurement,
    b: Measurement,
): Boolean = a.metric == b.metric && a.takenAt / MINUTE_MS == b.takenAt / MINUTE_MS && a.source.equals(b.source, ignoreCase = true)

class InMemoryHealthRepo : HealthRepo {
    private val rows = mutableListOf<Measurement>()
    private var nextId = 1L
    private val tick = MutableStateFlow(0L)

    override suspend fun upsert(m: Measurement): Boolean {
        val i = rows.indexOfFirst { sameSlot(it, m) }
        if (i >= 0) rows[i] = m.copy(id = rows[i].id) else rows += m.copy(id = nextId++)
        tick.value++
        return i >= 0
    }

    override suspend fun between(
        metric: HealthMetric,
        from: Long,
        to: Long,
    ) = rows.filter { it.metric == metric && it.takenAt in from..to }.sortedBy { it.takenAt }

    override suspend fun latest(metric: HealthMetric) = rows.filter { it.metric == metric }.maxByOrNull { it.takenAt }

    override suspend fun delete(ids: Collection<Long>) {
        rows.removeAll { it.id in ids }
        tick.value++
    }

    override fun changes(): Flow<Long> = tick
}
