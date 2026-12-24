package dev.clavent.startup

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * Engine warm-up ordering (perf report #4): MainActivity reports the first frame, then this waits —
 * off the main thread — for the phone-mcp server to be bound and verified before warming the engine,
 * so the spawn never competes with the first frame and the engine does not boot before its phone
 * tools exist. A bound that never verifies still warms up (the engine launch re-probes on its own
 * and falls back exactly as before); recovery mode ([startupFailed]) never warms anything.
 * [awaitPhoneMcpBound] runs on `Dispatchers.IO` and must not throw.
 */
class EngineWarmUpSequencer(
    private val scope: CoroutineScope,
    private val awaitPhoneMcpBound: suspend () -> Boolean,
    private val warmUp: () -> Unit,
    private val startupFailed: () -> Boolean,
) {
    @Volatile private var job: Job? = null

    /** Schedules one warm-up sequence; a call while one is already running is ignored. Main thread only. */
    fun onFirstFrame() {
        synchronized(this) {
            if (job?.isActive == true) return
            job = scope.launch(Dispatchers.IO) { runOnce() }
        }
    }

    /** The sequence itself, callable directly (tests): bound first, warm-up second, nothing in recovery. */
    suspend fun runOnce() {
        if (startupFailed()) return
        awaitPhoneMcpBound()
        if (!startupFailed()) warmUp()
    }
}
