// Adapted from dsh-android: app/src/main/java/io/github/jackwener/dsh/core/engine/EngineService.kt
// and docs/ENGINE-CONTRACT.md section 1.
// DSH_REF 283a6eafeba171f744951c0d4f3182e47f8f197f
// Licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
// Modified: no capability bridge socket (DSH_BRIDGE_FD is not given), config layers reset at every start,
// environment built in this process from EngineEnv (EngineLaunch, shared with the task engine).
package dev.clavent.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.system.Os
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import dev.clavent.MainActivity
import dev.clavent.R
import dev.clavent.keepalive.StatusDashboard
import io.github.jackwener.dsh.engine.NodeRuntime
import java.io.File

/**
 * Hosts Node + dsh in the `:engine` process (non-exported, bound only by [EngineConnection]). Node runs once per
 * process: when it exits the service stops and the process ends; the next chat message starts a fresh one.
 */
class EngineService : Service() {
    @Volatile private var started = false

    /** Called for every startForegroundService (onStartCommand), which is where Android expects it. */
    private fun goForeground() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, getString(R.string.channel_engine), NotificationManager.IMPORTANCE_MIN),
        )
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n =
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(getString(R.string.engine_running))
                .setContentIntent(open)
                .setOngoing(true)
                .setSilent(true)
                .build()
        // Gece tasarımı B: one notification for Clavent. While phone-mcp's status notification is up, the engine takes it
        // over as is (same id: Android keeps it while either service is in the foreground); otherwise its own.
        val shared =
            runCatching {
                manager.activeNotifications.firstOrNull { it.id == StatusDashboard.NOTIFICATION_ID && it.tag == null }?.notification
            }.getOrNull()
        val id = if (shared != null) StatusDashboard.NOTIFICATION_ID else NOTIFICATION_ID
        // A refused foreground start must not take the process down; the binder still works while bound.
        runCatching { ServiceCompat.startForeground(this, id, shared ?: n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
            .onFailure { Log.w(TAG, "startForeground refused", it) }
    }

    // Never re-created by the system on its own: the app restarts the engine when a chat needs it.
    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        goForeground()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder = binder

    private val binder =
        object : IEngineService.Stub() {
            override fun isRunning() = started

            override fun pid() = Process.myPid()

            override fun start(launchValues: Bundle): Bundle =
                synchronized(this) {
                    check(!started) { "engine already started in this process" }
                    started = true
                    // E7: binder carries only a few exception types; an install error crosses as IllegalStateException.
                    try {
                        launch(launchValues)
                    } catch (e: EngineInstallError) {
                        throw IllegalStateException(e.message, e)
                    }
                }
        }

    private fun launch(launchValues: Bundle): Bundle {
        val t0 = System.currentTimeMillis()
        // P0-5: launch values arrive from the main process in this Bundle (built at start time);
        // this process reads no SharedPreferences of its own.
        val values =
            EngineLaunchValues.fromJson(
                checkNotNull(launchValues.getString(KEY_LAUNCH_VALUES)) { "engine start without launch values" },
            )
        // Serialized install, bin links, DSH_HOME layer cleanup + app layer (shared with the task engine).
        val prepared =
            EngineLaunch.prepare(
                this,
                EngineLaunchReader(EngineLaunchValuesSource { values }),
            )
        val engineDir = prepared.engineDir
        // Values hold secrets (phone token): set, never logged.
        prepared.env.forEach { (k, v) -> Os.setenv(k, v, true) }
        val stdin = ParcelFileDescriptor.createPipe() // [read, write]
        val stdout = ParcelFileDescriptor.createPipe()
        val stderrFile = EngineHome.rotateLogs(File(filesDir, "logs"))
        val stderr =
            ParcelFileDescriptor.open(
                stderrFile,
                ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY or ParcelFileDescriptor.MODE_TRUNCATE,
            )
        val args = EngineEnv.argv(engineDir, proxy = prepared.proxy).toTypedArray()
        val inRead = stdin[0].detachFd()
        val outWrite = stdout[1].detachFd()
        val errWrite = stderr.detachFd()
        Thread(null, {
            val code =
                runCatching { NodeRuntime.nativeStart(args, inRead, outWrite, errWrite) }
                    .onFailure { Log.e(TAG, "node crashed", it) }
                    .getOrDefault(-1)
            Log.i(TAG, "node exited with $code")
            stopSelf()
            Process.killProcess(Process.myPid())
        }, "node-main", NODE_STACK).start()
        Log.i(TAG, "engine launched in ${System.currentTimeMillis() - t0} ms (proxy=${prepared.proxy})")
        return Bundle().apply {
            putParcelable(KEY_SDK_IN, stdin[1])
            putParcelable(KEY_SDK_OUT, stdout[0])
            // F2 recovery marker: EngineConnection reads this to know whether this generation
            // launched with phone tools or toolless (see PhoneMcpRecovery in :mcp).
            putBoolean(KEY_PHONE_TOOLS, prepared.phoneMcpVerified)
        }
    }

    companion object {
        private const val TAG = "EngineService"
        private const val CHANNEL_ID = "engine"
        private const val NOTIFICATION_ID = 3001
        private const val NODE_STACK = 16L * 1024 * 1024
        const val KEY_SDK_IN = "sdk_in"
        const val KEY_SDK_OUT = "sdk_out"

        /** True when this start handed the engine the verified phone-mcp endpoint (F2). */
        const val KEY_PHONE_TOOLS = "phone_tools"

        /** JSON EngineLaunchValues built by the main process for this start (P0-5). */
        const val KEY_LAUNCH_VALUES = "launch_values"
    }
}
