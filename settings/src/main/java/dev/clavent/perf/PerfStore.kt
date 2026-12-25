package dev.clavent.perf

import dev.clavent.diag.DiagLog
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * The performance-baseline samples in one small JSON file under filesDir (ADR-0070), following
 * [dev.clavent.usage.UsageStore]: a broken file is moved aside to `.bak` and reads as empty,
 * writes go through a sibling tmp moved over the live file atomically. Never leaves the phone;
 * holds no tool arguments and no content, only durations, levels and timestamps.
 *
 * Data is loaded once and cached in memory: tool calls can be frequent, and re-reading the file
 * on every call would cost more than the tools it measures. One store per process (the app's).
 */
class PerfStore(private val file: File) {
    @Serializable
    data class ColdStart(
        val at: Long,
        val durationMs: Long,
    )

    @Serializable
    data class BatterySample(
        val at: Long,
        val levelPercent: Int,
        val charging: Boolean,
        val idleSession: Long? = null,
    )

    @Serializable
    data class ToolCall(
        val at: Long,
        val tool: String,
        val durationMs: Long,
    )

    @Serializable
    data class Data(
        // Legacy coldStarts began at service startup and are not comparable. Keep the other rings.
        @SerialName("firstActivityFrames") val coldStarts: List<ColdStart> = emptyList(),
        val battery: List<BatterySample> = emptyList(),
        val toolCalls: List<ToolCall> = emptyList(),
    )

    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

    @Volatile private var cache: Data? = null

    private fun load(): Data {
        cache?.let { return it }
        val loaded =
            if (!file.exists()) {
                Data()
            } else {
                runCatching { json.decodeFromString<Data>(file.readText()) }.getOrElse {
                    runCatching { file.renameTo(File(file.parentFile, file.name + ".bak")) }
                    DiagLog.error("perf", "${file.name} unreadable; kept as ${file.name}.bak", it)
                    Data()
                }
            }
        cache = loaded
        return loaded
    }

    private fun save(data: Data) {
        cache = data
        file.parentFile?.mkdirs()
        val tmp = File(file.parentFile, file.name + ".tmp")
        tmp.writeText(json.encodeToString(data))
        runCatching {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        }.onFailure {
            Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    @Synchronized
    fun snapshot(): Data = load()

    @Synchronized
    fun addColdStart(
        durationMs: Long,
        at: Long = System.currentTimeMillis(),
    ) {
        val data = load()
        save(data.copy(coldStarts = PerfMath.trimColdStarts(data.coldStarts + ColdStart(at, durationMs))))
    }

    /** Records one battery sample unless the interval gate says the last one is still fresh. */
    @Synchronized
    fun addBattery(sample: BatterySample): Boolean {
        val data = load()
        if (!PerfMath.shouldRecordBattery(data.battery.lastOrNull()?.at, sample.at)) return false
        val kept = PerfMath.trimBattery(data.battery + sample, sample.at)
        save(data.copy(battery = kept))
        return true
    }

    @Synchronized
    fun addToolLatency(
        tool: String,
        durationMs: Long,
        at: Long = System.currentTimeMillis(),
    ) {
        val data = load()
        save(data.copy(toolCalls = PerfMath.trimToolCalls(data.toolCalls + ToolCall(at, tool, durationMs))))
    }

    @Synchronized
    fun coldStartMedianMs(): Long? = PerfMath.median(load().coldStarts.map { it.durationMs })

    @Synchronized
    fun lastColdStartMs(): Long? = load().coldStarts.lastOrNull()?.durationMs

    @Synchronized
    fun drainPercentPerHour(nowMs: Long = System.currentTimeMillis()): Double? {
        return PerfMath.drainPercentPerHour(load().battery, nowMs)
    }

    @Synchronized
    fun slowestTools(limit: Int = 5): List<ToolLatencyStat> = PerfMath.slowestTools(load().toolCalls, limit)
}
