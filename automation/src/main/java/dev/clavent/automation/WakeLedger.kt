package dev.clavent.automation

import dev.clavent.diag.DiagLog
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** How many past days of wake counters are kept (spec B.3: prune beyond 14 days). */
internal const val WAKE_RETENTION_DAYS = 14

/**
 * B1 measurement counters for one task on one local day: how often the phone woke for it, how many alarms were
 * delivered, how many runs started and finished (with failures, unmet conditions and duration), how many scheduled
 * wakes the budget skipped, and battery-cost proxies around runs. Serialized into `wake-ledger.json`.
 */
@Serializable
data class WakeDayCounters(
    var wakes: Int = 0,
    var alarms: Int = 0,
    var runs: Int = 0,
    var failures: Int = 0,
    var conditionUnmet: Int = 0,
    var skips: Int = 0,
    var queueFull: Int = 0,
    var durationMsTotal: Long = 0,
    var durationSamples: Int = 0,
    var batterySamples: Int = 0,
    var batteryMin: Int? = null,
    var batteryMax: Int? = null,
    var batteryDropTotal: Int = 0,
    var batteryDropSamples: Int = 0,
    var alarmDelayMsTotal: Long = 0,
    var alarmDelaySamples: Int = 0,
    var lastAlarmDelayMs: Long? = null,
    var lastBatteryPercent: Int? = null,
    var pendingBatteryStart: Int? = null,
    var lastWakeAt: Long = 0,
    var lastRunAt: Long = 0,
    var lastAlarmAt: Long = 0,
) {
    /** Records one battery reading in the min/max/last proxies; unknown readings leave the counters untouched. */
    fun sampleBattery(batteryPercent: Int?) {
        val level = batteryPercent?.coerceIn(MIN_PERCENT, MAX_PERCENT) ?: return
        batterySamples++
        lastBatteryPercent = level
        batteryMin = minOf(level, batteryMin ?: level)
        batteryMax = maxOf(level, batteryMax ?: level)
    }

    private companion object {
        const val MIN_PERCENT = 0
        const val MAX_PERCENT = 100
    }
}

/** How one finished run contributes to the counters (kept together so the record call stays small). */
data class WakeRunOutcome(
    val ok: Boolean,
    val conditionUnmet: Boolean,
    val durationMs: Long?,
)

/** B1/B2 store shape: `taskId -> yyyy-MM-dd -> counters`, plus the lifetime queue-full total. */
@Serializable
data class WakeLedgerData(
    val days: MutableMap<String, MutableMap<String, WakeDayCounters>> = mutableMapOf(),
    var queueFullTotal: Int = 0,
)

/**
 * B1 local store (`automation/wake-ledger.json`, spec B.3): counters only — never prompts, results or notification
 * content. Writes are atomic with a `.bak` mirror and the corrupt-file discipline of [TaskStore] (the damaged file
 * is preserved aside, a valid backup is restored); days beyond [WAKE_RETENTION_DAYS] are pruned on every record.
 */
class WakeLedger(
    dir: File,
    now: () -> Instant = { Instant.now() },
) {
    private val store = WakeLedgerFile(dir, now)
    private var cache: WakeLedgerData? = null

    /** A copy of [taskId]'s counters for [day] (all zeros when nothing was recorded that day). */
    @Synchronized
    fun snapshot(
        taskId: String,
        day: LocalDate,
    ): WakeDayCounters = loaded().days[taskId]?.get(day.toString())?.copy() ?: WakeDayCounters()

    /** A copy of the whole store: write-time pruning has already dropped days beyond the retention window. */
    @Synchronized
    fun data(): WakeLedgerData {
        val source = loaded()
        val days =
            source.days.mapValues { (_, byDay) ->
                byDay.mapValues { (_, counters) -> counters.copy() }.toMutableMap()
            }
        return WakeLedgerData(days.toMutableMap(), source.queueFullTotal)
    }

    /** An automatic wake (timer tick due, connector tick): the phone woke for this task. */
    @Synchronized
    fun recordWake(
        taskId: String,
        atMillis: Long,
        zone: ZoneId,
        batteryPercent: Int?,
    ) {
        mutate(taskId, atMillis, zone) { counters ->
            counters.wakes++
            counters.lastWakeAt = atMillis
            counters.sampleBattery(batteryPercent)
        }
    }

    /** An exact-alarm delivery for this task, with how late it arrived when the schedule is known. */
    @Synchronized
    fun recordAlarmDelivery(
        taskId: String,
        atMillis: Long,
        zone: ZoneId,
        delayMs: Long?,
        batteryPercent: Int?,
    ) {
        mutate(taskId, atMillis, zone) { counters ->
            counters.alarms++
            counters.wakes++
            counters.lastAlarmAt = atMillis
            counters.lastWakeAt = atMillis
            if (delayMs != null) {
                counters.alarmDelayMsTotal += delayMs.coerceAtLeast(0)
                counters.alarmDelaySamples++
                counters.lastAlarmDelayMs = delayMs.coerceAtLeast(0)
            }
            counters.sampleBattery(batteryPercent)
        }
    }

    /** A run of this task started (enqueued): remembers the battery level as the run's cost baseline. */
    @Synchronized
    fun recordRunStarted(
        taskId: String,
        atMillis: Long,
        zone: ZoneId,
        batteryPercent: Int?,
    ) {
        mutate(taskId, atMillis, zone) { counters ->
            counters.runs++
            counters.lastRunAt = atMillis
            if (batteryPercent != null) counters.pendingBatteryStart = batteryPercent
            counters.sampleBattery(batteryPercent)
        }
    }

    /** A run finished: outcome, duration and the battery drop since it started (the battery cost proxy). */
    @Synchronized
    fun recordRunFinished(
        taskId: String,
        atMillis: Long,
        zone: ZoneId,
        outcome: WakeRunOutcome,
        batteryPercent: Int?,
    ) {
        mutate(taskId, atMillis, zone) { counters ->
            if (!outcome.ok) counters.failures++
            if (outcome.conditionUnmet) counters.conditionUnmet++
            if (outcome.durationMs != null) {
                counters.durationMsTotal += outcome.durationMs.coerceAtLeast(0)
                counters.durationSamples++
            }
            val start = counters.pendingBatteryStart
            if (start != null && batteryPercent != null) {
                counters.batteryDropTotal += (start - batteryPercent).coerceAtLeast(0)
                counters.batteryDropSamples++
            }
            counters.pendingBatteryStart = null
            counters.sampleBattery(batteryPercent)
        }
    }

    /** A scheduled wake the budget refused (B2); counted once per distinct skip episode by the caller. */
    @Synchronized
    fun recordSkip(
        taskId: String,
        atMillis: Long,
        zone: ZoneId,
    ) {
        mutate(taskId, atMillis, zone) { it.skips++ }
    }

    /** A queue-full refusal: per task when known, and always in the lifetime total. */
    @Synchronized
    fun recordQueueFull(
        taskId: String?,
        atMillis: Long,
        zone: ZoneId,
    ) {
        val data = loaded()
        data.queueFullTotal++
        pruneWakeData(data, Instant.ofEpochMilli(atMillis).atZone(zone).toLocalDate())
        if (taskId != null) {
            wakeBucket(data, taskId, atMillis, zone).queueFull++
        }
        store.save(data)
    }

    private fun mutate(
        taskId: String,
        atMillis: Long,
        zone: ZoneId,
        change: (WakeDayCounters) -> Unit,
    ) {
        val data = loaded()
        pruneWakeData(data, Instant.ofEpochMilli(atMillis).atZone(zone).toLocalDate())
        change(wakeBucket(data, taskId, atMillis, zone))
        store.save(data)
    }

    private fun loaded(): WakeLedgerData {
        cache?.let { return it }
        val data = store.load()
        cache = data
        return data
    }
}

/** The `(taskId, day)` bucket for [atMillis] in [zone], created on first use. */
internal fun wakeBucket(
    data: WakeLedgerData,
    taskId: String,
    atMillis: Long,
    zone: ZoneId,
): WakeDayCounters {
    val day = Instant.ofEpochMilli(atMillis).atZone(zone).toLocalDate().toString()
    return data.days.getOrPut(taskId) { mutableMapOf() }.getOrPut(day) { WakeDayCounters() }
}

/** Drops day buckets older than the retention window ending at [today] (unparseable keys go with them). */
internal fun pruneWakeData(
    data: WakeLedgerData,
    today: LocalDate,
) {
    val cutoff = today.minusDays(WAKE_RETENTION_DAYS.toLong())
    val iterator = data.days.values.iterator()
    while (iterator.hasNext()) {
        val byDay = iterator.next()
        byDay.keys.retainAll { key ->
            val day = runCatching { LocalDate.parse(key) }.getOrNull()
            day != null && day.isAfter(cutoff)
        }
        if (byDay.isEmpty()) iterator.remove()
    }
}

/** The `wake-ledger.json` file: atomic writes, a `.bak` mirror and corrupt-file recovery (see [WakeLedger]). */
internal class WakeLedgerFile(
    dir: File,
    private val now: () -> Instant,
) {
    private val file = File(dir, "wake-ledger.json")
    private val backup = File(dir, "wake-ledger.json.bak")
    private val json =
        Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            prettyPrint = true
        }

    fun load(): WakeLedgerData {
        if (!file.exists()) {
            val restored = decodeBackup()
            if (restored != null) runCatching { writeAtomic(file, encode(restored)) }
            return restored ?: WakeLedgerData()
        }
        return try {
            json.decodeFromString<WakeLedgerData>(file.readText())
        } catch (e: SerializationException) {
            recoverCorrupt(e)
        } catch (e: IOException) {
            DiagLog.error(TAG, "${file.name} unreadable (IO); left untouched for a later retry", e)
            WakeLedgerData()
        }
    }

    fun save(data: WakeLedgerData) {
        try {
            val text = encode(data)
            writeAtomic(file, text)
            writeAtomic(backup, text)
        } catch (e: IOException) {
            DiagLog.error(TAG, "wake ledger save failed", e)
        }
    }

    private fun encode(data: WakeLedgerData): String = json.encodeToString(data)

    private fun decodeBackup(): WakeLedgerData? {
        return runCatching { json.decodeFromString<WakeLedgerData>(backup.readText()) }.getOrNull()
    }

    private fun recoverCorrupt(error: SerializationException): WakeLedgerData {
        val preserved = preserveCorrupt()
        DiagLog.error(TAG, "${file.name} unreadable; kept as ${preserved?.name ?: file.name}", error)
        if (preserved == null) return WakeLedgerData()
        val restored = decodeBackup()
        if (restored != null) runCatching { writeAtomic(file, encode(restored)) }
        return restored ?: WakeLedgerData()
    }

    private fun writeAtomic(
        target: File,
        text: String,
    ) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun preserveCorrupt(): File? {
        val stamp = TIMESTAMP.format(now())
        var preserved = File(file.parentFile, "${file.name}.corrupt-$stamp")
        var suffix = 1
        while (preserved.exists()) {
            preserved = File(file.parentFile, "${file.name}.corrupt-$stamp-${suffix++}")
        }
        if (file.renameTo(preserved)) return preserved
        return try {
            file.copyTo(preserved)
            if (preserved.exists() && preserved.length() == file.length()) {
                file.delete()
                preserved
            } else {
                preserved.delete()
                null
            }
        } catch (e: IOException) {
            DiagLog.error(TAG, "preserve copy failed for ${file.name}", e)
            runCatching { preserved.delete() }
            null
        }
    }

    private companion object {
        const val TAG = "wake-ledger"
        val TIMESTAMP: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss").withZone(ZoneOffset.UTC)
    }
}

/** B1 summary shown on Diagnostics: today's counters plus the trailing [WakeSummaries.WINDOW_DAYS]-day window. */
data class WakeSummary(
    val todayWakes: Int = 0,
    val todayAlarms: Int = 0,
    val todayRuns: Int = 0,
    val todayFailures: Int = 0,
    val todaySkips: Int = 0,
    val todayConditionUnmet: Int = 0,
    val windowRuns: Int = 0,
    val windowFailures: Int = 0,
    val failurePercent: Int = 0,
    val durationAvgMs: Long? = null,
    val batteryMin: Int? = null,
    val batteryMax: Int? = null,
    val batteryDropAvg: Int? = null,
    val alarmDelayAvgMs: Long? = null,
    val queueFullTotal: Int = 0,
    val trackedTasks: Int = 0,
)

/** Running totals behind [WakeSummaries.summarize], one day bucket at a time. */
private class WakeAccumulator {
    var todayWakes = 0
    var todayAlarms = 0
    var todayRuns = 0
    var todayFailures = 0
    var todaySkips = 0
    var todayConditionUnmet = 0
    var windowRuns = 0
    var windowFailures = 0
    var durationTotal = 0L
    var durationSamples = 0
    var batteryMin: Int? = null
    var batteryMax: Int? = null
    var dropTotal = 0
    var dropSamples = 0
    var delayTotal = 0L
    var delaySamples = 0
    val tracked = mutableSetOf<String>()

    fun add(
        taskId: String,
        day: LocalDate,
        counters: WakeDayCounters,
        today: LocalDate,
        windowStart: LocalDate,
    ) {
        if (day == today) {
            todayWakes += counters.wakes
            todayAlarms += counters.alarms
            todayRuns += counters.runs
            todayFailures += counters.failures
            todaySkips += counters.skips
            todayConditionUnmet += counters.conditionUnmet
        }
        if (!day.isBefore(windowStart) && !day.isAfter(today)) {
            tracked += taskId
            windowRuns += counters.runs
            windowFailures += counters.failures
            durationTotal += counters.durationMsTotal
            durationSamples += counters.durationSamples
            dropTotal += counters.batteryDropTotal
            dropSamples += counters.batteryDropSamples
            delayTotal += counters.alarmDelayMsTotal
            delaySamples += counters.alarmDelaySamples
            counters.batteryMin?.let { batteryMin = minOf(it, batteryMin ?: it) }
            counters.batteryMax?.let { batteryMax = maxOf(it, batteryMax ?: it) }
        }
    }

    fun finish(queueFullTotal: Int): WakeSummary =
        WakeSummary(
            todayWakes = todayWakes,
            todayAlarms = todayAlarms,
            todayRuns = todayRuns,
            todayFailures = todayFailures,
            todaySkips = todaySkips,
            todayConditionUnmet = todayConditionUnmet,
            windowRuns = windowRuns,
            windowFailures = windowFailures,
            failurePercent = if (windowRuns == 0) 0 else windowFailures * PERCENT / windowRuns,
            durationAvgMs = if (durationSamples == 0) null else durationTotal / durationSamples,
            batteryMin = batteryMin,
            batteryMax = batteryMax,
            batteryDropAvg = if (dropSamples == 0) null else dropTotal / dropSamples,
            alarmDelayAvgMs = if (delaySamples == 0) null else delayTotal / delaySamples,
            queueFullTotal = queueFullTotal,
            trackedTasks = tracked.size,
        )

    private companion object {
        const val PERCENT = 100
    }
}

/** Pure B1 aggregation over a [WakeLedgerData] snapshot: no clock, no file access. */
object WakeSummaries {
    const val WINDOW_DAYS = 7

    fun summarize(
        data: WakeLedgerData,
        today: LocalDate,
    ): WakeSummary {
        val windowStart = today.minusDays((WINDOW_DAYS - 1).toLong())
        val acc = WakeAccumulator()
        data.days.forEach { (taskId, byDay) ->
            byDay.forEach { (dayKey, counters) ->
                runCatching { LocalDate.parse(dayKey) }.getOrNull()?.let { day ->
                    acc.add(taskId, day, counters, today, windowStart)
                }
            }
        }
        return acc.finish(data.queueFullTotal)
    }
}
