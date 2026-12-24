package dev.clavent.automation

/**
 * One short wake lock, owned by the work that acquired it (perf/keepalive-idle B): [releaseIfHeld] runs in a
 * finally, so success, failure and cancellation all let the phone sleep again. The lock itself is acquired
 * with a bounded timeout by the caller, never held across a long wait.
 */
fun interface WakeLockHandle {
    fun releaseIfHeld()
}

/** Runs [block] under [acquire]'s wake lock and releases it in finally, whatever [block] does. */
suspend fun <T> withShortWakeLock(
    acquire: () -> WakeLockHandle,
    block: suspend () -> T,
): T {
    val lock = acquire()
    try {
        return block()
    } finally {
        lock.releaseIfHeld()
    }
}
