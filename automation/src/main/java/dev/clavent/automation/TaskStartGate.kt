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
