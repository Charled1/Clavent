package dev.clavent.selfadb

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import androidx.core.app.RemoteInput

/**
 * After reboot (or when Wi-Fi comes up after it), re-enable wireless debugging when the one-time
 * WRITE_SECURE_SETTINGS grant is present. The link waits for Wi-Fi itself before writing (ADR-0063
 * item 7), so a boot-time broadcast with no network yet is a no-op wait, not a write.
 */
class SelfAdbBootReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        when (intent?.action) {
            Intent.ACTION_BOOT_COMPLETED,
            WifiManager.NETWORK_STATE_CHANGED_ACTION,
            -> {
                SelfAdbLink.configure(context.applicationContext)
                SelfAdbLink.onBootCompleted()
            }
            else -> Unit
        }
    }
}

/**
 * Receives the 6-digit pairing code typed into the notification's RemoteInput field (ADR-0063 decision 4).
 * Only our own action is honoured, and only while a pairing entry is open (state PAIRING): anything
 * else is ignored without touching the notification or starting a pairing attempt.
 */
class SelfAdbPairingReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent?,
    ) {
        if (intent?.action != ACTION_SUBMIT_CODE) return
        SelfAdbLink.configure(context.applicationContext)
        if (SelfAdbLink.state.value != SelfAdbState.PAIRING) return
        val code = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(KEY_CODE)?.toString().orEmpty()
        if (SelfAdbLink.submitPairingCode(code)) {
            val manager = context.getSystemService(NotificationManager::class.java)
            manager?.cancel(NOTIFICATION_ID)
        }
    }

    companion object {
        const val ACTION_SUBMIT_CODE = "dev.clavent.selfadb.SUBMIT_PAIRING_CODE"
        const val KEY_CODE = "self_adb_pairing_code"
        const val NOTIFICATION_ID = 4711
    }
}
