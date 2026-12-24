package dev.clavent.selfadb

import android.content.Context
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * One pairing attempt (ADR-0063 item 3): build the TLS identity, discover the pairing ports, then try
 * each port once. Identity and discovery failures degrade to "no pairing" here so the caller can end
 * in a terminal FAILED state; per-port failures are handled by [tryPairingPorts].
 */
internal object PairingAttempt {
    private const val TAG = "selfadb"
    private const val PAIR_DISCOVERY_MS = 12_000L
    private const val PAIR_TIMEOUT_MS = 15_000
    private const val LOOPBACK_HOST = "127.0.0.1"

    suspend fun run(
        context: Context,
        store: SelfAdbStore,
        code: String,
    ): Boolean {
        val tls = tlsOrNull(store) ?: return false
        val ports = discoverPorts(context)
        return tryPairingPorts(ports) { port ->
            AdbPairing(tls).pair(LOOPBACK_HOST, port, code, PAIR_TIMEOUT_MS)
        }
    }

    /** The TLS stack for the stored identity, or null (logged) when the key cannot be read or built. */
    fun tlsOrNull(store: SelfAdbStore): AdbTls? {
        var tls: AdbTls? = null
        try {
            tls = AdbTls(store.identity(), PlatformKeyingMaterialExporter)
        } catch (failure: AdbKeyUnreadableException) {
            DiagLog.log(TAG, "adb identity unavailable: ${failure.javaClass.simpleName}")
        } catch (failure: IOException) {
            DiagLog.log(TAG, "adb identity unavailable: ${failure.javaClass.simpleName}")
        } catch (failure: GeneralSecurityException) {
            DiagLog.log(TAG, "adb identity unavailable: ${failure.javaClass.simpleName}")
        } catch (failure: IllegalArgumentException) {
            DiagLog.log(TAG, "adb identity unavailable: ${failure.javaClass.simpleName}")
        } catch (failure: IllegalStateException) {
            DiagLog.log(TAG, "adb identity unavailable: ${failure.javaClass.simpleName}")
        }
        return tls
    }

    private suspend fun discoverPorts(context: Context): List<Int> {
        var ports = emptyList<Int>()
        try {
            ports = NsdAdbFinder(context).findPorts(AdbServiceTypes.PAIRING, PAIR_DISCOVERY_MS)
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: IllegalArgumentException) {
            DiagLog.log(TAG, "pairing discovery failed: ${failure.javaClass.simpleName}")
        } catch (failure: SecurityException) {
            DiagLog.log(TAG, "pairing discovery failed: ${failure.javaClass.simpleName}")
        } catch (failure: IllegalStateException) {
            DiagLog.log(TAG, "pairing discovery failed: ${failure.javaClass.simpleName}")
        }
        return ports
    }
}
