package dev.clavent.voice

import android.Manifest
import android.app.KeyguardManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.assistant.AssistContext
import dev.clavent.assistant.AssistSheetActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * ADR-0055: while "Clavent diye uyandır" is on, a foreground service with a lasting notification listens for "Clavent"
 * and opens the assistant sheet, the same way the power key does (on the lock screen the owner gate is armed). It
 * pauses while Clavent's own sheet or voice mode is open or its voice uses the microphone.
 */
class WakeWordService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val main = Handler(Looper.getMainLooper())
    private var spotter: WakeWordSpotter? = null

    /** Battery-saver state (U3 low-power mode); refreshed on the system broadcast. */
    private val powerSave = MutableStateFlow(false)
    private val powerReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                powerSave.value = isPowerSave()
            }
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val app = application as ClaventApp
        val guard = getSharedPreferences(GUARD_PREFS, MODE_PRIVATE)
        runCatching {
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        }.onFailure { dev.clavent.diag.DiagLog.error("wakeword", "startForeground failed", it) }
        if (WakeWord.disableAfterCrash(guard.getBoolean(GUARD_RUNNING, false))) {
            // The last run died inside the native spotter: stay off rather than crash the app again.
            guard.edit().putBoolean(GUARD_RUNNING, false).commit()
            app.settings.setWakeWord(false)
            dev.clavent.diag.DiagLog.error("wakeword", "spotter died last run; wake word turned off", null)
            stopSelf()
            return
        }
        powerSave.value = isPowerSave()
        runCatching {
            registerReceiver(
                powerReceiver,
                IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
                ContextCompat.RECEIVER_EXPORTED,
            )
        }
        scope.launch {
            combine(app.settings.wakeWord, app.voiceSurfaces, app.voice.state, powerSave) { on, surfaces, state, save ->
                WakeWord.shouldListen(
                    on,
                    micGranted(this@WakeWordService),
                    surfaces,
                    state == VoiceState.IDLE,
                    powerSave = save,
                )
            }.collect { listen -> if (listen) resume() else pause() }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == ACTION_OFF) {
            (application as ClaventApp).settings.setWakeWord(false)
            stopSelf()
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(powerReceiver) }
        scope.cancel()
        pause()
        super.onDestroy()
    }

    private fun isPowerSave(): Boolean = getSystemService(PowerManager::class.java)?.isPowerSaveMode == true

    private fun resume() {
        if (spotter != null) return
        val guard = getSharedPreferences(GUARD_PREFS, MODE_PRIVATE)
        spotter =
            WakeWordSpotter(assets, onWake = { main.post { wake() } }, onRunning = { on -> guard.edit().putBoolean(GUARD_RUNNING, on).commit() })
                .also { it.start() }
    }

    private fun pause() {
        val s = spotter ?: return
        spotter = null
        s.stop()
    }

    private fun wake() {
        val app = application as ClaventApp
        if (!app.settings.wakeWord.value) return
        pause()
        val locked = getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == true
        AssistContext.Holder.start(locked)
        if (locked) app.ownerGate.arm() else app.ownerGate.disarm()
        startActivity(
            Intent(this, AssistSheetActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        )
    }

    private fun notification(): android.app.Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.wake_channel), NotificationManager.IMPORTANCE_LOW))
        val off =
            PendingIntent.getService(
                this,
                0,
                Intent(this, WakeWordService::class.java).setAction(ACTION_OFF),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_clavent)
            .setContentTitle(getString(R.string.wake_notification_title))
            .setContentText(getString(R.string.wake_notification_text))
            .setOngoing(true)
            .addAction(0, getString(R.string.wake_notification_off), off)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "wakeword"
        private const val NOTIFICATION_ID = 4_721
        private const val ACTION_OFF = "dev.clavent.wakeword.OFF"
        private const val GUARD_PREFS = "wakeword_guard"
        private const val GUARD_RUNNING = "running"

        fun micGranted(context: Context) =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        /** Starts or stops the service to match the setting. */
        fun sync(context: Context) {
            val on = (context.applicationContext as ClaventApp).settings.wakeWord.value
            val intent = Intent(context, WakeWordService::class.java)
            if (on && micGranted(context)) {
                runCatching { context.startForegroundService(intent) }
                    .onFailure { dev.clavent.diag.DiagLog.error("wakeword", "start failed", it) }
            } else {
                context.stopService(intent)
            }
        }
    }
}
