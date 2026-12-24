package dev.clavent.mcp

import java.util.concurrent.atomic.AtomicBoolean

/**
 * Single-flight guard for the phone-mcp bind, so two bind requests never run at once.
 *
 * KeepAliveService asks for a bind from onCreate (async, off-main) and again from the onStartCommand
 * that runs right after it; while the first bind was still running the second one used to start a
 * concurrent bind, and the two writers of the port file raced (see [PhoneMcpEndpoint.writePort]).
 * [tryRun] drops a request that arrives while a bind is in flight instead of queueing it: the running
 * bind is the same work, and a later start command may retry freely once the gate is free again
 * (including after a failed bind, whose exception still frees the gate).
 */
class PhoneMcpBindGate {
    private val inFlight = AtomicBoolean(false)

    /** Runs [block] only when no other run is in flight; true when it ran, false when it was dropped. */
    fun tryRun(block: () -> Unit): Boolean {
        if (!inFlight.compareAndSet(false, true)) return false
        try {
            block()
        } finally {
            inFlight.set(false)
        }
        return true
    }
}
