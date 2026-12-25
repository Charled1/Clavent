package dev.clavent.unlock

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.app.NotificationCompat
import dev.clavent.ClaventApp
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.tools.screen.PhoneAccessibilityService
import kotlinx.coroutines.launch

private const val UNLOCK_FAILED_ID = 3

/** Opens the lock screen for the agent and locks it again when the work ends (ADR-0042). */
internal fun startScreenUnlock(app: ClaventApp): ScreenUnlocker {
    val watcher = RelockWatcher.shared
    val unlocker =
        ScreenUnlocker(
            AndroidUnlockDevice(app) {
                PhoneAccessibilityService.instance?.let { svc ->
                    object : UnlockAccessibility {
                        override fun keyguardNodes() = svc.keyguardNodes()

                        override suspend fun swipe(
                            x1: Float,
                            y1: Float,
                            x2: Float,
                            y2: Float,
                            durationMs: Long,
                            displayId: Int,
                        ): Boolean = svc.swipe(x1, y1, x2, y2, durationMs, displayId)

                        override suspend fun tap(
                            x: Float,
                            y: Float,
                            long: Boolean,
                            displayId: Int,
                        ): Boolean = svc.tap(x, y, long, displayId)
                    }
                }
            },
            enabled = { app.settings.unlockEnabled.value },
            pin = { app.secrets.get(UNLOCK_PIN) },
            onWrongPin = {
                app.settings.setUnlockEnabled(false)
                notifyUnlockFailed(app)
            },
            onUnlocked = watcher::unlockedByUs,
            audit = { line ->
                app.audit.write(line)
                unlockStatus(line, System.currentTimeMillis())?.let(app.settings::setLastUnlock)
            },
        )
    val lockReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) = watcher.screenOff()
        }
    app.registerReceiver(lockReceiver, IntentFilter(Intent.ACTION_SCREEN_OFF))
    // ADR-0053: the owner unlocking the phone themself ends a lock-screen session's wait; Clavent's own PIN unlock does not.
    val presentReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                if (!watcher.ours) app.ownerGate.ownerPresent()
            }
        }
    app.registerReceiver(presentReceiver, IntentFilter(Intent.ACTION_USER_PRESENT))
    val busy = app.screenWorkActive
    val driver =
        RelockDriver(
            watcher,
            lock = {
                when {
                    PhoneAccessibilityService.instance?.lockScreen() == true -> "a11y"
                    runCatching { ShizukuShell.exec("input keyevent 223", 5_000).code == 0 }.getOrDefault(false) -> "shizuku"
                    else -> null
                }
            },
            audit = app.audit::write,
        )
    app.scope.launch { driver.run(busy) }
    return unlocker
}

private fun notifyUnlockFailed(app: ClaventApp) {
    val open =
        PendingIntent.getActivity(
            app,
            3,
            Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    val n =
        NotificationCompat.Builder(app, "tasks")
            .setSmallIcon(R.drawable.ic_stat_clavent)
            .setContentTitle(app.getString(R.string.unlock_failed_title))
            .setContentText(app.getString(R.string.unlock_failed_text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(app.getString(R.string.unlock_failed_text)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
    runCatching { app.getSystemService(NotificationManager::class.java).notify(UNLOCK_FAILED_ID, n) }
}
