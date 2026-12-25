package dev.clavent.keepalive

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import java.util.concurrent.atomic.AtomicLong

/** Break the sample pair even when the screen turns on or power connects briefly between readings. */
internal class IdleSession(private val context: Context) : BroadcastReceiver() {
    private val power = context.getSystemService(PowerManager::class.java)
    private val session = AtomicLong(System.currentTimeMillis())
    private val registered =
        runCatching {
            val filter =
                IntentFilter(Intent.ACTION_SCREEN_ON).apply {
                    addAction(Intent.ACTION_POWER_CONNECTED)
                }
            ContextCompat.registerReceiver(context, this, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        }.isSuccess

    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        session.incrementAndGet()
    }

    fun current(): Long? = if (registered && power?.isInteractive == false) session.get() else null

    fun close() {
        if (registered) runCatching { context.unregisterReceiver(this) }
    }
}
