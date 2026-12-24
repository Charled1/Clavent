package dev.clavent.selfadb

import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.security.GeneralSecurityException

/** Exponential backoff shared by the boot re-enable, the connect retry, and their tests. */
internal object RetryBackoff {
    /** Delay after [failureIndex] consecutive failures (0 for the first): base, 2x, 4x, capped at [maxMs]. */
    fun delayMs(
        failureIndex: Int,
        baseMs: Long,
        maxMs: Long,
    ): Long {
        require(failureIndex >= 0) { "failure index must not be negative" }
        require(baseMs > 0) { "backoff base must be positive" }
        require(maxMs >= baseMs) { "backoff cap must not be below the base" }
        var delay = baseMs
        var step = 0
        while (step < failureIndex && delay < maxMs) {
            delay = minOf(maxMs, delay * DOUBLE)
            step++
        }
        return minOf(delay, maxMs)
    }

    private const val DOUBLE = 2L
}

/**
 * Connect-retry state (ADR-0063 item 10): consecutive failures grow the wait exponentially (capped);
 * a success resets the streak to zero, so the next drop starts from the base delay again.
 */
internal class ConnectRetryPolicy(
    val maxAttempts: Int,
    private val baseMs: Long,
    private val maxMs: Long,
) {
    private var failures = 0

    val consecutiveFailures: Int
        @Synchronized get() = failures

    /** Records one failed attempt and returns the wait before the next one. */
    @Synchronized
    fun recordFailure(): Long {
        val delay = RetryBackoff.delayMs(failures, baseMs, maxMs)
        failures++
        return delay
    }

    @Synchronized
    fun recordSuccess() {
        failures = 0
    }
}

/** Runs [attempt] up to [ConnectRetryPolicy.maxAttempts] times, sleeping the backoff between attempts. */
internal suspend fun <T> withConnectRetry(
    policy: ConnectRetryPolicy,
    sleep: suspend (Long) -> Unit,
    attempt: suspend () -> T,
): T {
    var lastFailure: IOException? = null
    var attempts = 0
    while (attempts < policy.maxAttempts) {
        attempts++
        try {
            val result = attempt()
            policy.recordSuccess()
            return result
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: IOException) {
            lastFailure = failure
            val delay = policy.recordFailure()
            if (attempts < policy.maxAttempts) sleep(delay)
        }
    }
    throw lastFailure ?: IOException("connect attempts exhausted")
}

/**
 * Tries each discovered pairing [port] once, in order. An IOException or RuntimeException (or any other
 * failure the pairing stack lets through) on one port never aborts the remaining ports and never escapes:
 * the caller always gets a plain true/false and can end in a terminal state.
 */
internal fun tryPairingPorts(
    ports: List<Int>,
    attempt: (Int) -> Unit,
): Boolean {
    var paired = false
    for (port in ports) {
        try {
            attempt(port)
            paired = true
            break
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: AdbPairingException) {
            DiagLog.log(TAG, "pairing on port $port failed: ${failure.reason}")
        } catch (failure: IOException) {
            DiagLog.log(TAG, "pairing on port $port failed: ${failure.javaClass.simpleName}")
        } catch (failure: GeneralSecurityException) {
            DiagLog.log(TAG, "pairing on port $port failed: ${failure.javaClass.simpleName}")
        } catch (failure: IllegalArgumentException) {
            DiagLog.log(TAG, "pairing on port $port failed: ${failure.javaClass.simpleName}")
        } catch (failure: IllegalStateException) {
            DiagLog.log(TAG, "pairing on port $port failed: ${failure.javaClass.simpleName}")
        } catch (failure: ArithmeticException) {
            DiagLog.log(TAG, "pairing on port $port failed: ${failure.javaClass.simpleName}")
        }
    }
    return paired
}

private const val TAG = "selfadb"

/**
 * Boot sequencing (ADR-0063 item 7): wait for Wi-Fi to be available first (AOSP turns the setting back
 * off while Wi-Fi is not ready), bounded by [MAX_WIFI_WAITS] callback waits with backoff, and only then
 * write `adb_wifi_enabled=1` twice, because even two immediate writes can be undone on some builds.
 */
internal object BootWifiReenable {
    internal const val MAX_WIFI_WAITS = 3
    internal const val WIFI_WAIT_BASE_MS = 2_000L
    internal const val WIFI_WAIT_MAX_MS = 30_000L
    internal const val WRITE_RETRY_DELAY_MS = 2_000L

    suspend fun run(
        awaitWifi: suspend () -> Boolean,
        writeWifiEnabled: () -> Boolean,
        sleep: suspend (Long) -> Unit,
    ): Boolean {
        var ready = false
        var waits = 0
        while (waits < MAX_WIFI_WAITS && !ready) {
            ready = awaitWifi()
            if (!ready && waits < MAX_WIFI_WAITS - 1) {
                sleep(RetryBackoff.delayMs(waits, WIFI_WAIT_BASE_MS, WIFI_WAIT_MAX_MS))
            }
            waits++
        }
        if (!ready) return false
        val firstWrite = writeWifiEnabled()
        sleep(WRITE_RETRY_DELAY_MS)
        val secondWrite = writeWifiEnabled()
        return firstWrite || secondWrite
    }
}
