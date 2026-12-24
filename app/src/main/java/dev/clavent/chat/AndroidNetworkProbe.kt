package dev.clavent.chat

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged

/**
 * [NetworkProbe] over ConnectivityManager: online means the active network carries both
 * NET_CAPABILITY_INTERNET and NET_CAPABILITY_VALIDATED — a link with reachable internet,
 * not just Wi-Fi/cellular association. [online] follows the default network's callbacks.
 */
class AndroidNetworkProbe(context: Context) : NetworkProbe {
    private val appContext = context.applicationContext

    override fun isOnline(): Boolean =
        appContext.getSystemService(ConnectivityManager::class.java)?.let { manager ->
            val network = runCatching { manager.activeNetwork }.getOrNull()
            val capabilities = network?.let { runCatching { manager.getNetworkCapabilities(it) }.getOrNull() }
            capabilities != null && validated(capabilities)
        } ?: false

    override val online: Flow<Boolean> =
        callbackFlow {
            val manager = appContext.getSystemService(ConnectivityManager::class.java)
            if (manager == null) {
                trySend(false)
                awaitClose { }
            } else {
                trySend(isOnline())
                val callback =
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            trySend(isOnline())
                        }

                        override fun onLost(network: Network) {
                            trySend(isOnline())
                        }

                        override fun onCapabilitiesChanged(
                            network: Network,
                            capabilities: NetworkCapabilities,
                        ) {
                            trySend(validated(capabilities))
                        }
                    }
                runCatching { manager.registerDefaultNetworkCallback(callback) }
                    .onFailure { DiagLog.log(TAG, "network callback registration failed: ${it.javaClass.simpleName}") }
                awaitClose { runCatching { manager.unregisterNetworkCallback(callback) } }
            }
        }.distinctUntilChanged()

    private fun validated(capabilities: NetworkCapabilities): Boolean =
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}

private const val TAG = "network-probe"
