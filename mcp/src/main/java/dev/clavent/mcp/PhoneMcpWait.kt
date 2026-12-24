package dev.clavent.mcp

/**
 * The app and engine processes start together, so the phone-mcp server may still be binding when the engine
 * launches (device 2026-12-13: probed 2 s after process start, failed once, the engine ran without phone tools).
 */
object PhoneMcpWait {
    const val PROBE_ATTEMPTS = 20
    const val PROBE_RETRY_MS = 500L

    /**
     * Re-reads the recorded port (the server may still be binding, or fall back to another port) and probes it,
     * up to [attempts] tries [delayMs] apart. The port to hand the engine, or null when none verified.
     */
    fun awaitVerified(
        readPort: () -> Int?,
        probe: (Int) -> Boolean,
        attempts: Int = PROBE_ATTEMPTS,
        delayMs: Long = PROBE_RETRY_MS,
        sleep: (Long) -> Unit = Thread::sleep,
    ): Int? {
        repeat(attempts) { i ->
            val port = readPort()
            val verified = PhoneMcpEndpoint.decide(port, port != null && probe(port))
            if (verified != null) return verified
            if (i < attempts - 1) sleep(delayMs)
        }
        return null
    }

    /**
     * The suspending twin of [awaitVerified] (perf report #4): same port re-reads, probes and budget,
     * but the wait is a cancellable [kotlinx.coroutines.delay] instead of a blocked thread, so the
     * app process can sequence engine warm-up behind the phone-mcp bind. [probe] blocks (HTTP), so
     * call this from `Dispatchers.IO`.
     */
    suspend fun awaitVerifiedAsync(
        readPort: () -> Int?,
        probe: (Int) -> Boolean,
        attempts: Int = PROBE_ATTEMPTS,
        delayMs: Long = PROBE_RETRY_MS,
        sleep: suspend (Long) -> Unit = { kotlinx.coroutines.delay(it) },
    ): Int? {
        repeat(attempts) { i ->
            val port = readPort()
            val verified = PhoneMcpEndpoint.decide(port, port != null && probe(port))
            if (verified != null) return verified
            if (i < attempts - 1) sleep(delayMs)
        }
        return null
    }
}
