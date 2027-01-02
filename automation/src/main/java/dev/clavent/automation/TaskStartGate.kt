package dev.clavent.automation

import dev.clavent.mcp.PauseGate

/**
 * A queued run starts only while Clavent is not paused (D.14): it waits for Resume, so its run timeout does not tick
 * during the pause. Stop (or the pause running out) means it never starts; returns whether [start] ran.
 */
suspend fun startWhenOpen(
    gate: PauseGate,
    start: suspend () -> Unit,
): Boolean {
    if (!gate.await()) return false
    start()
    return true
}

/** Unsupported sensors fail open. Never start the timeout while waiting for cooling. */
suspend fun awaitCooling(
    read: () -> Int?,
    wait: suspend () -> Unit,
) {
    while ((read() ?: return) >= android.os.PowerManager.THERMAL_STATUS_SEVERE) wait()
}

fun thermalLevel(context: android.content.Context): Int? =
    if (android.os.Build.VERSION.SDK_INT < 29) {
        null
    } else {
        runCatching {
            context.getSystemService(android.os.PowerManager::class.java)?.currentThermalStatus
        }.getOrNull()
    }
