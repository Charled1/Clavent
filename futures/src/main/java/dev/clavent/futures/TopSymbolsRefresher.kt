package dev.clavent.futures

import kotlinx.coroutines.CancellationException

/** Keeps the automatic Top 20 at most an hour old; on any failure the cached list stays and a later tick retries. */
class TopSymbolsRefresher(
    private val fetch: suspend () -> List<String>,
    private val settings: FuturesSettings,
    private val clock: () -> Long,
) {
    private var retryAt = 0L

    /** True when a new list was stored. An empty or failed fetch waits [RETRY_MS] before the next try. */
    suspend fun refreshIfStale(): Boolean {
        val now = clock()
        val last = settings.watchlistUpdatedAt.value
        if (last != null && now - last < MAX_AGE_MS) return false
        if (now < retryAt) return false
        val symbols =
            try {
                fetch()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                retryAt = now + RETRY_MS
                return false
            }
        if (symbols.isEmpty()) {
            retryAt = now + RETRY_MS
            return false
        }
        retryAt = 0L
        settings.setAutoWatchlist(symbols, now)
        return true
    }

    companion object {
        const val MAX_AGE_MS = 3_600_000L
        const val RETRY_MS = 300_000L
    }
}
