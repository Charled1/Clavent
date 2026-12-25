package dev.clavent.perf

import java.time.ZonedDateTime
import kotlin.math.ceil

/** One tool's latency summary over the calls kept in the ring (ADR-0070). */
data class ToolLatencyStat(
    val tool: String,
    val count: Int,
    val p50Ms: Long,
    val p95Ms: Long,
)

/**
 * Pure math of the on-device performance baseline (ADR-0070): nearest-rank percentiles, ring
 * trimming and the unplugged-only battery drain. No Android types, so every rule is unit tested
 * on the JVM.
 */
object PerfMath {
    private const val HOUR_MS = 3_600_000L

    const val MAX_COLD_STARTS = 20
    const val MAX_TOOL_CALLS = 200
    const val BATTERY_KEEP_MS = 48L * HOUR_MS
    const val BATTERY_INTERVAL_MS = 15L * 60 * 1000
    const val DRAIN_WINDOW_MS = 24L * HOUR_MS

    data class NightDrain(val minutes: Long, val drop: Int)

    /** Last completed local midnight–06:00 window. Ignore charging, long gaps and implausible samples. */
    fun nightDrain(
        samples: List<PerfStore.BatterySample>,
        now: ZonedDateTime,
        screenOffOnly: Boolean = false,
    ): NightDrain? {
        val date = if (now.hour < 6) now.toLocalDate().minusDays(1) else now.toLocalDate()
        val start = date.atStartOfDay(now.zone).toInstant().toEpochMilli()
        val end = date.atTime(6, 0).atZone(now.zone).toInstant().toEpochMilli()
        var covered = 0L
        var drop = 0
        val window = samples.filter { it.at in start..end }.sortedBy { it.at }
        for ((a, b) in window.zipWithNext()) {
            if (screenOffOnly && (a.idleSession == null || a.idleSession != b.idleSession)) continue
            val duration = b.at - a.at
            if (a.charging || b.charging || duration !in 1L..(2 * BATTERY_INTERVAL_MS)) continue
            if (a.levelPercent !in 0..100 || b.levelPercent !in 0..a.levelPercent) continue
            covered += duration
            drop += a.levelPercent - b.levelPercent
        }
        return if (covered >= 3 * HOUR_MS) NightDrain(covered / 60_000L, drop) else null
    }

    private const val PERCENT_MIN = 0
    private const val PERCENT_MAX = 100
    private const val MEDIAN_PERCENT = 50
    private const val P95_PERCENT = 95
    private const val RANK_FLOOR = 1

    /** Nearest-rank percentile: the value at ceil(percent / 100 * n) in sorted order. */
    fun percentile(
        values: List<Long>,
        percent: Int,
    ): Long? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val clamped = percent.coerceIn(PERCENT_MIN, PERCENT_MAX)
        val rank = ceil(clamped * sorted.size.toDouble() / PERCENT_MAX).toInt()
        return sorted[(rank - RANK_FLOOR).coerceIn(0, sorted.lastIndex)]
    }

    fun median(values: List<Long>): Long? = percentile(values, MEDIAN_PERCENT)

    /** First screen: first frame minus the activity-start mark, on one monotonic clock. */
    fun coldStartDurationMs(
        startElapsedMs: Long,
        firstFrameElapsedMs: Long,
    ): Long? =
        if (startElapsedMs <= 0 || firstFrameElapsedMs < startElapsedMs) {
            null
        } else {
            firstFrameElapsedMs - startElapsedMs
        }

    /** At most one battery sample per interval; the first sample (no predecessor) always records. */
    fun shouldRecordBattery(
        lastAtMs: Long?,
        nowMs: Long,
        intervalMs: Long = BATTERY_INTERVAL_MS,
    ): Boolean = lastAtMs == null || nowMs - lastAtMs >= intervalMs

    fun trimColdStarts(
        samples: List<PerfStore.ColdStart>,
        max: Int = MAX_COLD_STARTS,
    ): List<PerfStore.ColdStart> = samples.sortedBy { it.at }.takeLast(max.coerceAtLeast(0))

    fun trimBattery(
        samples: List<PerfStore.BatterySample>,
        nowMs: Long,
        keepMs: Long = BATTERY_KEEP_MS,
    ): List<PerfStore.BatterySample> = samples.filter { it.at >= nowMs - keepMs }.sortedBy { it.at }

    /** The ring behind the tool stats: only the newest [MAX_TOOL_CALLS] calls overall are kept. */
    fun trimToolCalls(
        calls: List<PerfStore.ToolCall>,
        max: Int = MAX_TOOL_CALLS,
    ): List<PerfStore.ToolCall> = calls.sortedBy { it.at }.takeLast(max.coerceAtLeast(0))

    /**
     * Drain in percent per hour over the last [windowMs]: only intervals where both ends are
     * unplugged count, in numerator and denominator alike; an unplugged interval whose level
     * rose is anomalous and skipped entirely. Null when no such interval was observed.
     */
    fun drainPercentPerHour(
        samples: List<PerfStore.BatterySample>,
        nowMs: Long,
        windowMs: Long = DRAIN_WINDOW_MS,
    ): Double? {
        val window =
            samples
                .filter { it.at >= nowMs - windowMs && it.at <= nowMs }
                .sortedBy { it.at }
        var dropPercent = 0.0
        var durationMs = 0L
        for (i in 1 until window.size) {
            val prev = window[i - 1]
            val curr = window[i]
            val dtMs = curr.at - prev.at
            val drop = (prev.levelPercent - curr.levelPercent).toDouble()
            val unplugged = !prev.charging && !curr.charging
            if (unplugged && dtMs > 0 && drop >= 0) {
                dropPercent += drop
                durationMs += dtMs
            }
        }
        return if (durationMs <= 0) null else dropPercent * HOUR_MS / durationMs
    }

    /** Per-tool p50/p95 over the kept calls, slowest p95 first (tool name breaks ties). */
    fun slowestTools(
        calls: List<PerfStore.ToolCall>,
        limit: Int = 5,
    ): List<ToolLatencyStat> =
        calls
            .groupBy { it.tool }
            .map { (tool, group) ->
                val durations = group.map { it.durationMs }
                ToolLatencyStat(
                    tool = tool,
                    count = group.size,
                    p50Ms = percentile(durations, MEDIAN_PERCENT) ?: 0L,
                    p95Ms = percentile(durations, P95_PERCENT) ?: 0L,
                )
            }.sortedWith(
                compareByDescending<ToolLatencyStat> { it.p95Ms }
                    .thenByDescending { it.p50Ms }
                    .thenBy { it.tool },
            ).take(limit.coerceAtLeast(0))
}
