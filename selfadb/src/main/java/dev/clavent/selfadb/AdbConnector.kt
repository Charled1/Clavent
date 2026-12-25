package dev.clavent.selfadb

import android.content.Context
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CancellationException
import java.io.IOException
import java.security.GeneralSecurityException

/** One connect round (ADR-0063 item 4): cached port first, then mDNS discovery, loopback only. */
internal object AdbConnector {
    @Throws(IOException::class)
    suspend fun openOnce(
        context: Context,
        tls: AdbTls,
        store: SelfAdbStore,
        timeoutMs: Int,
    ): AdbConnection {
        val candidates = mutableListOf<Int>()
        store.cachedPort()?.let { candidates += it }
        val discovered =
            try {
                NsdAdbFinder(context).findPorts(AdbServiceTypes.CONNECT, CONNECT_DISCOVERY_MS)
            } catch (failure: CancellationException) {
                throw failure
            } catch (failure: IllegalArgumentException) {
                DiagLog.log(TAG, "connect discovery failed: ${failure.javaClass.simpleName}")
                emptyList()
            } catch (failure: SecurityException) {
                DiagLog.log(TAG, "connect discovery failed: ${failure.javaClass.simpleName}")
                emptyList()
            } catch (failure: IllegalStateException) {
                DiagLog.log(TAG, "connect discovery failed: ${failure.javaClass.simpleName}")
                emptyList()
            }
        candidates += discovered
        var lastFailure: IOException? = null
        for (port in candidates.distinct()) {
            try {
                val connection = AdbConnection.open(LOOPBACK_HOST, port, tls, timeoutMs)
                store.savePort(port)
                DiagLog.log(TAG, "connected to adbd on loopback port $port")
                return connection
            } catch (failure: IOException) {
                lastFailure = failure
                DiagLog.log(TAG, "connect on port $port failed: ${failure.javaClass.simpleName}")
            } catch (failure: IllegalArgumentException) {
                lastFailure = IOException("connect on port $port failed", failure)
                DiagLog.log(TAG, "connect on port $port failed: ${failure.javaClass.simpleName}")
            } catch (failure: IllegalStateException) {
                lastFailure = IOException("connect on port $port failed", failure)
                DiagLog.log(TAG, "connect on port $port failed: ${failure.javaClass.simpleName}")
            } catch (failure: GeneralSecurityException) {
                lastFailure = IOException("connect on port $port failed", failure)
                DiagLog.log(TAG, "connect on port $port failed: ${failure.javaClass.simpleName}")
            }
        }
        throw lastFailure ?: IOException("no wireless debugging port found on this device")
    }

    private const val TAG = "selfadb"
    private const val CONNECT_DISCOVERY_MS = 3_000L
    private const val LOOPBACK_HOST = "127.0.0.1"
}
