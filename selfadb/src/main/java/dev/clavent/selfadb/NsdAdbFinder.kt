package dev.clavent.selfadb

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Finds adbd service ports on this device; only ports whose resolved host is this device are returned. */
fun interface AdbServiceFinder {
    suspend fun findPorts(
        serviceType: String,
        timeoutMs: Long,
    ): List<Int>
}

/**
 * [NsdManager] discovery for `_adb-tls-pairing._tcp` / `_adb-tls-connect._tcp`. A multicast lock is held
 * while listening (some builds drop multicast without it); collection ends at the timeout or shortly
 * after the first valid service resolves, whichever comes first.
 */
class NsdAdbFinder(context: Context) : AdbServiceFinder {
    private val appContext: Context = context.applicationContext

    override suspend fun findPorts(
        serviceType: String,
        timeoutMs: Long,
    ): List<Int> =
        withContext(Dispatchers.IO) {
            val nsd = appContext.getSystemService(NsdManager::class.java) ?: return@withContext emptyList<Int>()
            val lock = acquireMulticastLock()
            try {
                discover(nsd, serviceType, timeoutMs)
            } finally {
                runCatching { lock?.release() }
            }
        }

    private fun acquireMulticastLock(): WifiManager.MulticastLock? {
        val wifi = runCatching { appContext.getSystemService(WifiManager::class.java) }.getOrNull()
        val lock = wifi?.let { runCatching { it.createMulticastLock(LOCK_NAME) }.getOrNull() }
        lock?.setReferenceCounted(false)
        runCatching { lock?.acquire() }
        return lock
    }

    private suspend fun discover(
        nsd: NsdManager,
        serviceType: String,
        timeoutMs: Long,
    ): List<Int> {
        val ports = linkedSetOf<Int>()
        val gathered = CompletableDeferred<Unit>()
        val resolveListener =
            object : NsdManager.ResolveListener {
                override fun onResolveFailed(
                    serviceInfo: NsdServiceInfo,
                    errorCode: Int,
                ) = Unit

                override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                    if (accept(serviceInfo)) {
                        val first = synchronized(ports) { ports.add(serviceInfo.port) }
                        if (first) gathered.complete(Unit)
                    }
                }
            }
        val discoveryListener =
            object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(serviceType: String?) = Unit

                override fun onDiscoveryStopped(serviceType: String?) = Unit

                override fun onStartDiscoveryFailed(
                    serviceType: String?,
                    errorCode: Int,
                ) {
                    gathered.complete(Unit)
                }

                override fun onStopDiscoveryFailed(
                    serviceType: String?,
                    errorCode: Int,
                ) = Unit

                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    runCatching { nsd.resolveService(serviceInfo, resolveListener) }
                }

                override fun onServiceLost(serviceInfo: NsdServiceInfo) = Unit
            }
        try {
            nsd.discoverServices(serviceType, NsdManager.PROTOCOL_DNS_SD, discoveryListener)
            withTimeoutOrNull(timeoutMs) { gathered.await() }
            // A short grace period collects sibling advertisements (toggling wireless debugging can
            // leave a stale twin behind).
            delay(GRACE_MS)
        } catch (failure: IllegalArgumentException) {
            // Discovery is best-effort: whatever resolved already is what the caller gets.
            DiagLog.log(TAG, "service discovery failed: ${failure.message}")
        } finally {
            runCatching { nsd.stopServiceDiscovery(discoveryListener) }
        }
        return synchronized(ports) { ports.toList() }
    }

    private fun accept(serviceInfo: NsdServiceInfo): Boolean {
        // serviceInfo.host is the pre-API-34 accessor; getHostAddress() does not exist on API 31-33 devices.
        val host = serviceInfo.host?.hostAddress
        val locals = AdbHosts.localInterfaceAddresses()
        return serviceInfo.port in 1..MAX_PORT && host != null && AdbHosts.isOwnAddress(host, locals)
    }

    companion object {
        private const val TAG = "selfadb"
        private const val LOCK_NAME = "clavent-selfadb"
        private const val GRACE_MS = 500L
        private const val MAX_PORT = 65535
    }
}
