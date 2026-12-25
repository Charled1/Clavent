package dev.clavent.selfadb

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.provider.Settings
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

/**
 * The production side of the boot re-enable (ADR-0063 item 7): suspend until a Wi-Fi network is
 * available (ConnectivityManager network callback, with an active-network fast path), and write
 * `adb_wifi_enabled=1` when `WRITE_SECURE_SETTINGS` is held. The sequencing (bounded waits, then the
 * two writes) lives in [BootWifiReenable] so it is unit-testable without Android.
 */
internal object WifiDebuggingBoot {
    /** Writes `adb_wifi_enabled=1`; false when the permission is missing or the write is refused. */
    fun writeEnabled(context: Context): Boolean {
        val granted =
            context.checkSelfPermission(
                Manifest.permission.WRITE_SECURE_SETTINGS,
            ) == PackageManager.PERMISSION_GRANTED
        var written = false
        if (granted) {
            written =
                runCatching {
                    val resolver = context.contentResolver
                    Settings.Global.putInt(resolver, "adb_wifi_enabled", WIFI_ENABLED_VALUE)
                }.getOrDefault(false)
        }
        return written
    }

    /** True once a Wi-Fi transport is available; false when none appears within [timeoutMs]. */
    suspend fun awaitWifi(
        context: Context,
        timeoutMs: Long,
    ): Boolean {
        val manager = context.getSystemService(ConnectivityManager::class.java)
        return manager != null && (wifiActive(manager) || awaitWifiCallback(manager, timeoutMs))
    }

    private fun wifiActive(manager: ConnectivityManager): Boolean {
        val active = runCatching { manager.activeNetwork }.getOrNull()
        val capabilities = active?.let { runCatching { manager.getNetworkCapabilities(it) }.getOrNull() }
        return capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    private suspend fun awaitWifiCallback(
        manager: ConnectivityManager,
        timeoutMs: Long,
    ): Boolean =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine { continuation ->
                val callback =
                    object : ConnectivityManager.NetworkCallback() {
                        override fun onAvailable(network: Network) {
                            val capabilities = runCatching { manager.getNetworkCapabilities(network) }.getOrNull()
                            val wifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
                            if (wifi && continuation.isActive) {
                                runCatching { manager.unregisterNetworkCallback(this) }
                                continuation.resume(true)
                            }
                        }
                    }
                continuation.invokeOnCancellation { runCatching { manager.unregisterNetworkCallback(callback) } }
                try {
                    val request =
                        NetworkRequest
                            .Builder()
                            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                            .build()
                    manager.registerNetworkCallback(request, callback)
                } catch (failure: SecurityException) {
                    DiagLog.log(TAG, "wifi callback registration denied: ${failure.javaClass.simpleName}")
                    if (continuation.isActive) continuation.resume(false)
                } catch (failure: IllegalArgumentException) {
                    DiagLog.log(TAG, "wifi callback registration failed: ${failure.javaClass.simpleName}")
                    if (continuation.isActive) continuation.resume(false)
                }
            }
        } ?: false

    private const val WIFI_ENABLED_VALUE = 1
    private const val TAG = "selfadb"
}
