package dev.clavent.mcp

import java.net.BindException

/**
 * Why binding the phone-mcp port can fail once: right after an app update the old process (or a previous
 * service instance) may still hold the port for a moment, so [run] retries a busy-port bind a few times
 * with a short, growing backoff. Exhausting the attempts returns the [BindException] as a failed
 * [Result] instead of throwing, so the caller can log it and stay alive without a listener.
 *
 * A bind failure is recognised anywhere in the thrown exception's cause chain: Ktor's CIO engine does
 * not throw the [BindException] bare from a non-blocking start, it surfaces it wrapped in a
 * cancellation of its server job. A failure without a [BindException] in its chain (including a real
 * cancellation of the caller) is not retried and propagates unchanged.
 */
object BindRetry {
    const val MAX_ATTEMPTS = 5
    const val INITIAL_BACKOFF_MS = 100L

    fun <T> run(
        maxAttempts: Int = MAX_ATTEMPTS,
        initialBackoffMs: Long = INITIAL_BACKOFF_MS,
        sleep: (Long) -> Unit = { Thread.sleep(it) },
        bind: () -> T,
    ): Result<T> {
        require(maxAttempts > 0) { "maxAttempts must be positive" }
        var backoffMs = initialBackoffMs
        var attempt = 0
        var result: Result<T>? = null
        while (result == null) {
            attempt++
            val outcome = runCatching(bind)
            val failure = outcome.exceptionOrNull()
            val bindFailure = failure?.let { bindCause(it) }
            if (failure != null && bindFailure == null) outcome.getOrThrow()
            result =
                when {
                    failure == null -> outcome
                    bindFailure != null && attempt >= maxAttempts -> Result.failure(bindFailure)
                    bindFailure != null && sleepQuietly(backoffMs, sleep) -> {
                        backoffMs *= 2
                        null
                    }
                    else -> Result.failure(InterruptedException("bind retry interrupted"))
                }
        }
        return result
    }

    /** The [BindException] behind [t] (itself, or wrapped by the engine), or null when there is none. */
    fun bindCause(t: Throwable): BindException? {
        val chain = generateSequence(t) { it.cause }
        return chain.filterIsInstance<BindException>().firstOrNull()
    }

    /** Sleeps, or false (with the interrupt flag restored) when the sleep is interrupted. */
    private fun sleepQuietly(
        ms: Long,
        sleep: (Long) -> Unit,
    ): Boolean =
        try {
            sleep(ms)
            true
        } catch (interrupted: InterruptedException) {
            Thread.currentThread().interrupt()
            false
        }
}
