package dev.clavent.perf

import android.app.Activity
import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Process
import android.os.SystemClock
import dev.clavent.ClaventApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

private const val KB_PER_MB = 1024
private const val ENGINE_PROCESS_SUFFIX = ":engine"

/**
 * * The process can start for a background service hours before MainActivity.
 * Time the first activity creation to its first posted frame, once per process.
 */
object PerfColdStart {
    @Volatile private var startedElapsedMs = 0L
    private val recorded = AtomicBoolean(false)

    fun markStart() {
        startedElapsedMs = SystemClock.elapsedRealtime()
    }

    /** The duration for this process's first frame, or null once one was already taken. */
    fun takeFirstFrameDuration(firstFrameElapsedMs: Long): Long? {
        val duration = PerfMath.coldStartDurationMs(startedElapsedMs, firstFrameElapsedMs) ?: return null
        return if (recorded.compareAndSet(false, true)) duration else null
    }
}

/** Records the first activity's startup time (off the main thread) and marks the activity fully drawn. */
fun recordColdStart(
    activity: Activity,
    app: ClaventApp,
) {
    val duration = PerfColdStart.takeFirstFrameDuration(SystemClock.elapsedRealtime()) ?: return
    activity.reportFullyDrawn()
    app.scope.launch(Dispatchers.IO) { app.perf.addColdStart(duration, System.currentTimeMillis()) }
}

/** PSS in MB for the app process and for the `:engine` process when one is running. */
data class MemorySnapshot(
    val appPssMb: Int?,
    val enginePssMb: Int?,
)

private fun pssMb(
    am: ActivityManager,
    pid: Int?,
): Int? {
    val info = pid?.let { runCatching { am.getProcessMemoryInfo(intArrayOf(it)).firstOrNull() }.getOrNull() }
    return info?.totalPss?.div(KB_PER_MB)
}

/** One memory snapshot, taken when the Diagnostics screen opens (ADR-0070). */
fun readMemorySnapshot(context: Context): MemorySnapshot {
    val am = context.getSystemService(ActivityManager::class.java) ?: return MemorySnapshot(null, null)
    val processes = runCatching { am.runningAppProcesses.orEmpty() }.getOrDefault(emptyList())
    val enginePid = processes.firstOrNull { it.processName.endsWith(ENGINE_PROCESS_SUFFIX) }?.pid
    return MemorySnapshot(appPssMb = pssMb(am, Process.myPid()), enginePssMb = pssMb(am, enginePid))
}

/** The current battery level and charging state, or null when no level can be read. */
fun readBatterySample(
    context: Context,
    nowMs: Long = System.currentTimeMillis(),
): PerfStore.BatterySample? {
    val battery = context.getSystemService(BatteryManager::class.java)
    val level = battery?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
    return if (battery == null || level == null || level !in 0..PERCENT_MAX) {
        null
    } else {
        val power = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val plugged = power?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        PerfStore.BatterySample(at = nowMs, levelPercent = level, charging = plugged != 0 || battery.isCharging)
    }
}

/** Records the current battery sample unless the store's 15-minute gate keeps the last one. */
fun recordBatterySample(
    context: Context,
    store: PerfStore,
    idleSession: () -> Long?,
) {
    val before = idleSession()
    val sample = readBatterySample(context) ?: return
    val idle = before?.takeIf { !sample.charging && it == idleSession() }
    store.addBattery(sample.copy(idleSession = idle))
}

private const val PERCENT_MAX = 100
