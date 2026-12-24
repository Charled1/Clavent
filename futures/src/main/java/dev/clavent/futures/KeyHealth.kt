package dev.clavent.futures

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Binance rejected the active key. [networkChanged]: the phone's network changed since the last accepted request. */
data class KeyAlert(
    val networkChanged: Boolean,
)

/**
 * Tracks whether Binance still accepts the active key. A rejection (-2015/-2014) raises one [KeyAlert] per streak; the
 * next accepted signed request clears it. The network id comes from Android, never from an outside "what is my IP" service.
 */
class KeyHealth(
    private val network: () -> String?,
) {
    private val lock = Any()
    private val _alert = MutableStateFlow<KeyAlert?>(null)
    val alert: StateFlow<KeyAlert?> = _alert.asStateFlow()
    private var lastGoodNetwork: String? = null

    fun succeeded() {
        synchronized(lock) {
            lastGoodNetwork = currentNetwork()
            _alert.value = null
        }
    }

    /** Returns the alert only for the first rejection of a streak, so it is announced once. */
    fun rejected(): KeyAlert? =
        synchronized(lock) {
            if (_alert.value != null) return@synchronized null
            val now = currentNetwork()
            val good = lastGoodNetwork
            KeyAlert(networkChanged = good != null && now != null && now != good).also { _alert.value = it }
        }

    private fun currentNetwork(): String? = runCatching(network).getOrNull()

    companion object {
        /** Binance codes for an invalid key, IP or permission (-2015) and a malformed key (-2014). */
        val KEY_REJECTED_CODES = setOf(-2015, -2014)
    }
}
