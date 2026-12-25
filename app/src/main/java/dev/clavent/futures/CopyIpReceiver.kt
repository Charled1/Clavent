package dev.clavent.futures

import android.content.BroadcastReceiver
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import dev.clavent.R

/** "Copy IP" on the notice about a refused Binance key. Not exported; it only fills the clipboard, the notice stays. */
class CopyIpReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        intent.getStringExtra(EXTRA_IP)?.let { copyIp(context, it) }
    }

    companion object {
        const val EXTRA_IP = "ip"
    }
}

/** Puts the address on the clipboard, ready to paste into the key's IP list. */
fun copyIp(
    context: Context,
    ip: String,
) {
    context
        .getSystemService(ClipboardManager::class.java)
        ?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.futures_key_alert_copy), ip))
    Toast.makeText(context, context.getString(R.string.futures_key_alert_copied, ip), Toast.LENGTH_SHORT).show()
}

/** What happened and what to do, for the notice and the banner on the Futures page. */
fun KeyAlert.noticeText(context: Context): String =
    when {
        ip != null -> context.getString(R.string.futures_key_alert_ip, ip)
        networkChanged -> context.getString(R.string.futures_key_alert_network)
        else -> context.getString(R.string.futures_key_alert_invalid)
    }
