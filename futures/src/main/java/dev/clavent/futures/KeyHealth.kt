package dev.clavent.futures

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Binance rejected the active key. [networkChanged]: the phone's network changed since the last accepted request.
 * [ip]: the address Binance saw the request come from, when its answer names it; the one to add to the key's IP list.
 */
data class KeyAlert(
    val networkChanged: Boolean,
    val ip: String? = null,
)

/**
 * Tracks whether Binance still accepts the active key. A rejection (-2015/-2014) raises one [KeyAlert] per streak, and
 * another when the address changes meanwhile; the next accepted signed request clears it. The address is read from
 * Binance's own answer and the network id comes from Android, never from an outside "what is my IP" service.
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

    /** Returns the alert for the first rejection of a streak and for each new address after it, so each is announced once. */
    fun rejected(message: String = ""): KeyAlert? =
        synchronized(lock) {
            val ip = requestIp(message)
            val shown = _alert.value
            if (shown != null && (ip == null || ip == shown.ip)) return@synchronized null
            val now = currentNetwork()
            val good = lastGoodNetwork
            KeyAlert(networkChanged = good != null && now != null && now != good, ip = ip).also { _alert.value = it }
        }

    private fun currentNetwork(): String? = runCatching(network).getOrNull()

    companion object {
        /** Binance codes for an invalid key, IP or permission (-2015) and a malformed key (-2014). */
        val KEY_REJECTED_CODES = setOf(-2015, -2014)

        private val REQUEST_IP = Regex("""request ip:\s*([0-9a-fA-F:.]+)""", RegexOption.IGNORE_CASE)
        private val IPV4 = Regex("""((25[0-5]|2[0-4]\d|1?\d?\d)(\.(?!$)|$)){4}""")
        private val IPV6 = Regex("""(?=.*:.*:)[0-9a-fA-F:]{2,39}""")

        /** The address in "…, request ip: 203.0.113.7", or null when the message holds none. */
        fun requestIp(message: String): String? =
            REQUEST_IP
                .find(message)
                ?.groupValues
                ?.get(1)
                ?.trimEnd('.')
                ?.takeIf { IPV4.matches(it) || IPV6.matches(it) }
    }
}
