package dev.clavent.futures

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** One tick of the shared poller: last good prices, when they landed, and whether they have gone stale. */
data class MarkPriceState(
    val prices: Map<String, Double> = emptyMap(),
    val updatedAt: Long? = null,
    val stale: Boolean = false,
    val failures: Int = 0,
)

/**
 * The single mark-price poller behind the Vadeli rows: one batched fetch per tick serves every visible symbol,
 * instead of each row polling its own symbol. Rows observe [state]; a failed tick keeps the last prices and flags
 * them [MarkPriceState.stale] so the screen can say the data is old instead of showing it as live.
 */
class MarkPricePoller(
    private val fetch: (Set<String>) -> Map<String, Double>,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val mutableState = MutableStateFlow(MarkPriceState())

    val state: StateFlow<MarkPriceState> = mutableState.asStateFlow()

    suspend fun tickOnce(symbols: Set<String>): MarkPriceState {
        val wanted = symbols.map { it.uppercase() }.toSet()
        if (wanted.isNotEmpty()) {
            val fetched =
                try {
                    fetch(wanted).entries.associate { it.key.uppercase() to it.value }.filterKeys { it in wanted }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            mutableState.value =
                if (fetched != null) {
                    MarkPriceState(prices = fetched, updatedAt = clock(), stale = false, failures = 0)
                } else {
                    val failed = mutableState.value
                    failed.copy(stale = true, failures = failed.failures + 1)
                }
        }
        return mutableState.value
    }

    /** Delay before the next tick: the base interval while healthy, backing off (capped) while fetches fail. */
    fun nextDelayMs(): Long {
        val failures = mutableState.value.failures
        if (failures <= 0) return BASE_DELAY_MS
        val shifted = BASE_DELAY_MS shl failures.coerceAtMost(MAX_BACKOFF_SHIFTS)
        return minOf(shifted, MAX_DELAY_MS)
    }

    companion object {
        const val BASE_DELAY_MS = 5_000L
        const val MAX_DELAY_MS = 60_000L
        const val MAX_BACKOFF_SHIFTS = 10
    }
}

/**
 * Whether the Vadeli screen shows its offline banner: the phone has no validated network, the
 * account sync failed, or mark prices went stale. Connectivity alone must suffice: opening the
 * screen in airplane mode fails no fetch yet (sync still pending, no mark tick ran), and the
 * banner still has to say the stored rows are not live.
 */
fun offlineBannerVisible(
    online: Boolean,
    syncFailed: Boolean,
    marksStale: Boolean,
): Boolean = !online || syncFailed || marksStale
