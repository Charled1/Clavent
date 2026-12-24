package dev.clavent.engine

/**
 * P0-08 crash-loop guard for the chat engine (the `:engine` process): when the engine crashes
 * [maxCrashes] times within [windowMs], starting it again is refused until the window expires, the
 * engine is repaired ([reset]) or a successful start clears the slate ([recordSuccess]).
 *
 * Pure logic with an injectable [clock]; reasons are short diagnostics only (never secrets/content).
 * Thread-safe: the connection records crashes off the relay collector while screens read the state.
 */
class EngineCrashGuard(
    private val clock: () -> Long = { System.currentTimeMillis() },
    val maxCrashes: Int = MAX_CRASHES,
    val windowMs: Long = WINDOW_MS,
) {
    /** One recorded engine crash: when it happened and a short, secret-free reason. */
    data class Crash(
        val atMs: Long,
        val reason: String,
    )

    private val crashes = mutableListOf<Crash>()
    private var retryPending = false

    @Synchronized
    fun recordCrash(reason: String) {
        val now = clock()
        pruneLocked(now)
        crashes += Crash(now, reason)
    }

    @Synchronized
    fun isTripped(): Boolean {
        pruneLocked(clock())
        return crashes.size >= maxCrashes
    }

    @Synchronized
    fun recentCrashes(): List<Crash> {
        pruneLocked(clock())
        return crashes.toList()
    }

    /** Arms the one-shot retry; only meaningful (and only accepted) while tripped. */
    @Synchronized
    fun allowOneRetry() {
        if (trippedLocked()) {
            retryPending = true
        }
    }

    /**
     * Whether a new engine start may proceed. While tripped, an armed one-shot retry is consumed by
     * exactly one start attempt: if that start succeeds [recordSuccess] clears everything, if it
     * crashes the crash is recorded and the guard blocks again.
     */
    @Synchronized
    fun tryAcquireStart(): Boolean {
        val tripped = trippedLocked()
        val allowed = !tripped || retryPending
        retryPending = false
        return allowed
    }

    /** A started engine initialized fine: the loop is over. */
    @Synchronized
    fun recordSuccess() {
        crashes.clear()
        retryPending = false
    }

    /** Engine repair: the same reset as a successful run. */
    @Synchronized
    fun reset() {
        crashes.clear()
        retryPending = false
    }

    private fun trippedLocked(): Boolean {
        pruneLocked(clock())
        return crashes.size >= maxCrashes
    }

    private fun pruneLocked(now: Long) {
        crashes.removeAll { now - it.atMs >= windowMs }
    }

    companion object {
        const val MAX_CRASHES = 3
        const val WINDOW_MS = 5 * 60_000L
    }
}
