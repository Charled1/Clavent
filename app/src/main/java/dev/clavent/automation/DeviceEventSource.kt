package dev.clavent.automation

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import dev.clavent.ClaventApp
import dev.clavent.taskMemoryHook
import dev.clavent.tools.screen.PhoneAccessibilityService
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.merge
import java.util.concurrent.atomic.AtomicBoolean

/** B6/B7 app wiring: the shared audit log, the master-switch setting and the device edges. */
internal fun bindSelfScheduling(
    runner: TaskRunner,
    app: ClaventApp,
) {
    runner.wireSelfScheduling(app.audit::write, { app.settings.agentJobsEnabled.value }, DeviceEventSource.events(app))
    runner.memoryHook = app.taskMemoryHook()
}

/**
 * B6 device edges for `event` triggers, built from signals Clavent already observes (no new permission):
 * screen on/off and power connected/disconnected broadcasts, the [ConnectivityManager] network callback,
 * and the accessibility service's foreground package. Registration lives with the collecting coroutine
 * (the runner's lifetime); edges before collection starts are simply missed.
 */
internal object DeviceEventSource {
    private const val FOREGROUND_POLL_MS = 1_500L

    fun events(context: Context): Flow<DeviceEvent> = merge(systemEvents(context), foregroundEvents())

    private fun systemEvents(context: Context): Flow<DeviceEvent> =
        callbackFlow {
            val connected = AtomicBoolean(false)
            val receiver =
                object : BroadcastReceiver() {
                    override fun onReceive(
                        ctx: Context?,
                        intent: Intent?,
                    ) {
                        val kind =
                            when (intent?.action) {
                                Intent.ACTION_SCREEN_ON -> EventKinds.SCREEN_ON
                                Intent.ACTION_SCREEN_OFF -> EventKinds.SCREEN_OFF
                                Intent.ACTION_POWER_CONNECTED -> EventKinds.CHARGING
                                else -> null
                            }
                        if (kind != null) trySend(DeviceEvent(kind = kind, postTime = System.currentTimeMillis()))
                    }
                }
            val filter =
                IntentFilter().apply {
                    addAction(Intent.ACTION_SCREEN_ON)
                    addAction(Intent.ACTION_SCREEN_OFF)
                    addAction(Intent.ACTION_POWER_CONNECTED)
                    addAction(Intent.ACTION_POWER_DISCONNECTED)
                }
            context.registerReceiver(receiver, filter)
            val manager = context.getSystemService(ConnectivityManager::class.java)
            val callback =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        if (connected.compareAndSet(false, true)) {
                            trySend(DeviceEvent(kind = EventKinds.NETWORK, postTime = System.currentTimeMillis()))
                        }
                    }

                    override fun onLost(network: Network) {
                        connected.set(false)
                    }
                }
            runCatching { manager?.registerNetworkCallback(NetworkRequest.Builder().build(), callback) }
            awaitClose {
                runCatching { context.unregisterReceiver(receiver) }
                runCatching { manager?.unregisterNetworkCallback(callback) }
            }
        }

    /** The a11y foreground package as edges: polled (a volatile read), emitted only when it changes. */
    private fun foregroundEvents(): Flow<DeviceEvent> =
        flow {
            var last: String? = null
            while (true) {
                val pkg = PhoneAccessibilityService.instance?.foregroundPackage
                if (pkg != null && pkg != last) {
                    last = pkg
                    emit(
                        DeviceEvent(
                            kind = EventKinds.APP_FOREGROUND,
                            packageName = pkg,
                            postTime = System.currentTimeMillis(),
                        ),
                    )
                }
                delay(FOREGROUND_POLL_MS)
            }
        }
}
