package dev.clavent.health

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the phone says about a dangerous reading. No model writes it and no setting or tool turns it off (ADR-0113). */
enum class DangerStage {
    /** The first and the second one: rest, then measure again. */
    AGAIN,

    /** Three in a row, each measured at that moment. */
    CALL,

    /** A watch's blood pressure: a cuff has to say it. */
    USE_CUFF,
}

/** The dangerous readings in a row: when each was measured, and on which [side] of the range they are. */
data class DangerRun(
    val side: Int,
    val times: List<Long>,
) {
    val stage: DangerStage get() = if (times.size >= Danger.IN_A_ROW) DangerStage.CALL else DangerStage.AGAIN
}

object Danger {
    /** One reading can mislead, two may still be the same mistake (the user's decision, 2026-12-23). */
    const val IN_A_ROW = 3

    /** A reading typed in later than this proves nothing about now. */
    const val FRESH_MS = 30 * MINUTE_MS

    /** The watch's clock and the phone's may differ a little. */
    private const val AHEAD_MS = 2 * MINUTE_MS
    private const val AGAIN_SHOWN_MS = 60 * MINUTE_MS
    private const val CALL_SHOWN_MS = 24 * 60 * MINUTE_MS

    private const val SYSTOLIC = 180.0
    private const val DIASTOLIC = 120.0
    private const val OXYGEN = 92.0
    private const val SUGAR_LOW = 70.0
    private const val SUGAR_HIGH = 240.0

    /** 1 dangerously high, -1 dangerously low, null for everything else. */
    fun side(
        metric: HealthMetric,
        r: Reading,
    ): Int? =
        when (metric) {
            HealthMetric.BLOOD_PRESSURE -> if (r.v1 >= SYSTOLIC || (r.v2 ?: 0.0) >= DIASTOLIC) 1 else null
            HealthMetric.SPO2 -> if (r.v1 <= OXYGEN) -1 else null
            HealthMetric.GLUCOSE ->
                if (r.v1 < SUGAR_LOW) {
                    -1
                } else if (r.v1 > SUGAR_HIGH) {
                    1
                } else {
                    null
                }
            else -> null
        }

    /** Whether [m] tells about [now]: measured a moment ago, by a clock that is known. */
    fun fresh(
        m: Measurement,
        now: Long,
    ) = m.timeKnown && now - m.takenAt in -AHEAD_MS..FRESH_MS

    /** The run after the fresh reading [m]; null when it is back inside. */
    fun next(
        before: DangerRun?,
        m: Measurement,
    ): DangerRun? {
        val side = side(m.metric, m.reading) ?: return null
        // Older ones of another side or before a long pause do not stand in a row with this one.
        val row = before?.times.orEmpty().takeIf { before?.side == side && m.takenAt - before.times.last() <= FRESH_MS }.orEmpty()
        // Less than a minute apart is the same measurement written twice.
        return DangerRun(side, row.filter { m.takenAt - it >= MINUTE_MS } + m.takenAt)
    }

    /** Whether the Health page still shows [run]. */
    fun shown(
        run: DangerRun,
        now: Long,
    ) = now - run.times.last() < if (run.stage == DangerStage.CALL) CALL_SHOWN_MS else AGAIN_SHOWN_MS
}

/** Keeps the runs over a restart: only the moments, never a value. */
interface DangerStore {
    fun run(m: HealthMetric): DangerRun?

    fun save(
        m: HealthMetric,
        run: DangerRun?,
    )

    /** When a watch's blood pressure last asked for the cuff. */
    var cuffAskedAt: Long

    val version: StateFlow<Int>
}

class MemoryDangerStore : DangerStore {
    private val runs = mutableMapOf<HealthMetric, DangerRun>()
    private val ticks = MutableStateFlow(0)
    override var cuffAskedAt = 0L
    override val version: StateFlow<Int> = ticks

    override fun run(m: HealthMetric) = runs[m]

    override fun save(
        m: HealthMetric,
        run: DangerRun?,
    ) {
        if (run == null) runs -= m else runs[m] = run
        ticks.value++
    }
}

class SharedDangerStore(context: Context) : DangerStore {
    private val prefs = context.getSharedPreferences("health_danger", Context.MODE_PRIVATE)
    private val ticks = MutableStateFlow(0)
    override val version: StateFlow<Int> = ticks

    override var cuffAskedAt: Long
        get() = prefs.getLong(CUFF, 0)
        set(value) = prefs.edit().putLong(CUFF, value).apply()

    override fun run(m: HealthMetric): DangerRun? {
        val parts = prefs.getString(m.key, null)?.split(',')?.mapNotNull { it.toLongOrNull() }.orEmpty()
        return if (parts.size < 2) null else DangerRun(parts.first().toInt(), parts.drop(1))
    }

    override fun save(
        m: HealthMetric,
        run: DangerRun?,
    ) {
        val text = run?.let { (listOf(it.side.toLong()) + it.times).joinToString(",") }
        prefs.edit().putString(m.key, text).apply()
        ticks.value++
    }

    private companion object {
        const val CUFF = "cuff_asked_at"
    }
}

/** Looks at every reading that is written, whoever writes it. */
class DangerWatch(
    private val store: DangerStore,
    private val clock: () -> Long = System::currentTimeMillis,
    private val say: (Measurement, DangerStage) -> Unit,
    /** The "measure again" notice has served its purpose. */
    private val quiet: (HealthMetric) -> Unit = {},
) {
    /** True when the phone said something about [m]. */
    @Synchronized
    fun saw(m: Measurement): Boolean {
        val now = clock()
        if (m.metric !in WATCHED || !Danger.fresh(m, now)) return false
        if (!m.judged) return askCuff(m, now)
        val before = store.run(m.metric)
        // A reading from before the last one changes nothing about now.
        if (before != null && m.takenAt <= before.times.last() - MINUTE_MS) return false
        val run = Danger.next(before, m)
        if (run == before) return false
        store.save(m.metric, run)
        if (run == null) {
            if (before?.stage == DangerStage.AGAIN) quiet(m.metric)
            return false
        }
        say(m, run.stage)
        return true
    }

    private fun askCuff(
        m: Measurement,
        now: Long,
    ): Boolean {
        if (Danger.side(m.metric, m.reading) == null || now - store.cuffAskedAt < ASK_AGAIN_MS) return false
        store.cuffAskedAt = now
        say(m, DangerStage.USE_CUFF)
        return true
    }

    /** Readings were deleted: the ones that are gone no longer count. */
    suspend fun recheck(exists: suspend (HealthMetric, Long) -> Boolean) {
        for (m in WATCHED) {
            val run = store.run(m) ?: continue
            val left = run.times.filter { exists(m, it) }
            if (left.size == run.times.size) continue
            store.save(m, if (left.isEmpty()) null else run.copy(times = left))
            if (left.isEmpty()) quiet(m)
        }
    }

    private companion object {
        val WATCHED = listOf(HealthMetric.BLOOD_PRESSURE, HealthMetric.SPO2, HealthMetric.GLUCOSE)

        /** A watch that always reads too high would ask at every reading. */
        const val ASK_AGAIN_MS = 6 * 60 * MINUTE_MS
    }
}
