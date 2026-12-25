package dev.clavent.live

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.clavent.ClaventApp
import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.mcp.AgentStatus
import dev.clavent.policy.ApprovalCenter
import dev.clavent.tools.screen.OwnTouches
import dev.clavent.ui.ApprovalLook
import dev.clavent.ui.chat.liveFrame
import dev.clavent.ui.theme.ClaventTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Live use on the phone's own voice (ADR-0105): keeps the microphone while other apps are in front, with a lasting
 * notification, shows the strip, and lets go of both for a call, a locked screen or a headset that came off.
 */
class LiveService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val app get() = application as ClaventApp
    private var talk by mutableStateOf<LiveTalk?>(null)
    private var talkJobs: Job? = null
    private var window: LiveDockWindow? = null
    private var wide by mutableStateOf(false)
    private var goodbye: Job? = null

    /** When Clavent last worked on the user's own screen; a touch long after that is not about its work. */
    private var workedAt = Long.MIN_VALUE / 2

    private val interruptions =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                when (intent.action) {
                    Intent.ACTION_SCREEN_OFF -> talk?.session?.pause(LivePause.LOCKED)
                    AudioManager.ACTION_AUDIO_BECOMING_NOISY -> talk?.session?.pause(LivePause.AUDIO_ROUTE)
                }
            }
        }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val filter = IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(AudioManager.ACTION_AUDIO_BECOMING_NOISY) }
        ContextCompat.registerReceiver(this, interruptions, filter, ContextCompat.RECEIVER_EXPORTED)
        scope.launch {
            AgentStatus.screenActive.collect { if (it || workedAt > 0) workedAt = SystemClock.elapsedRealtime() }
        }
    }

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        // Android wants the notification even if nothing comes of it.
        val shown = runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, notification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE) }
        shown.onFailure { DiagLog.error("live", "startForeground failed", it) }
        when {
            intent?.action == ACTION_END && talk != null -> talk?.session?.end()
            intent?.action == ACTION_START && shown.isSuccess && LiveTalk.canStart(this) -> if (!running()) begin()
            talk == null -> stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        talk?.session?.end(LiveEnd.STOPPED)
        release()
        window?.close()
        window = null
        runCatching { unregisterReceiver(interruptions) }
        scope.cancel()
        super.onDestroy()
    }

    private fun running() = talk?.view?.value?.phase.let { it != null && it != LivePhase.ENDED }

    private fun begin() {
        goodbye?.cancel()
        val shown = window ?: LiveDockWindow(this, ::touchedOutside, { Strip() }, { Picture() }).also { window = it }
        val mine = LiveTalk(app, scope)
        talk = mine
        if (!shown.show()) {
            DiagLog.log("live", "the strip could not be shown")
            stopSelf()
            return
        }
        app.setLiveTalk(true)
        mine.start()
        talkJobs =
            scope.launch {
                launch { follow(mine) }
                launch { watchPicture(mine) }
                while (true) {
                    delay(TICK_MS)
                    // The news of a dark screen can come late; the microphone must not wait for it.
                    if (!getSystemService(PowerManager::class.java).isInteractive) mine.session.pause(LivePause.LOCKED)
                    if (inCall()) mine.session.pause(LivePause.CALL)
                    if (mine.view.value.phase == LivePhase.LIVE) mine.check()
                }
            }
    }

    private suspend fun follow(mine: LiveTalk) {
        mine.view.map { it.phase }.distinctUntilChanged().collect { phase ->
            window?.keepAwake(phase == LivePhase.LIVE || phase == LivePhase.CLOSING)
            if (phase != LivePhase.LIVE) window?.nowAt(null)
            if (phase == LivePhase.ENDED) over(mine)
        }
    }

    private suspend fun watchPicture(mine: LiveTalk) {
        combine(app.agentScreen.occupied, app.screenWorkActive, mine.view) { there, busy, v ->
            there && busy && v.phase == LivePhase.LIVE && v.hands != LiveHandsState.USER_HAS_IT
        }.distinctUntilChanged().collect {
            if (!it) wide = false
            window?.picture(it)
        }
    }

    /** The talk is over: microphone and notification go at once, the strip after a while or a tap. */
    private fun over(mine: LiveTalk) {
        LiveDesk.last = mine.view.value.summary
        val jobs = talkJobs
        talkJobs = null
        window?.picture(false)
        release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        goodbye =
            scope.launch {
                delay(GOODBYE_MS)
                stopSelf()
            }
        jobs?.cancel()
    }

    private fun release() {
        talk?.close()
        app.setLiveTalk(false)
    }

    private fun inCall(): Boolean =
        when (getSystemService(AudioManager::class.java).mode) {
            AudioManager.MODE_RINGTONE, AudioManager.MODE_IN_CALL, AudioManager.MODE_IN_COMMUNICATION -> true
            else -> false
        }

    /** A finger on the app under the strip. It takes the phone only from a Clavent that is touching the same screen. */
    private fun touchedOutside() {
        val mine = talk ?: return
        val onThisScreen = AgentStatus.screenActive.value || SystemClock.elapsedRealtime() - workedAt < WORK_LINGERS_MS
        val takes =
            app.settings.liveTouchTakes.value && mine.view.value.hands == LiveHandsState.WORKING && onThisScreen &&
                !app.agentScreen.onBackground && !OwnTouches.shared.mayBeOurs()
        if (takes) mine.session.takeOver()
    }

    @Composable
    private fun Strip() {
        val mine = talk ?: return
        val theme by app.settings.theme.collectAsState()
        val view by mine.view.collectAsState()
        val cards by app.approvals.pending.collectAsState()
        ClaventTheme(theme) {
            LiveDockUi(
                view,
                cards.firstOrNull(),
                wide,
                LiveDockActs({ act(mine, it) }, { mine.mute(!view.muted) }, ::allow, { app.approvals.resolve(it.id, false) }) {
                    window?.nowAt(it.takeIf { mine.view.value.phase == LivePhase.LIVE })
                },
            )
        }
    }

    @Composable
    private fun Picture() {
        val theme by app.settings.theme.collectAsState()
        val displayId by app.agentScreen.displayId.collectAsState()
        ClaventTheme(theme) { LivePip(liveFrame(app, PICTURE_WIDTH), displayId, wide) { wide = !wide } }
    }

    private fun act(
        mine: LiveTalk,
        act: LiveAct,
    ) {
        val s = mine.session
        when (act) {
            LiveAct.STOP_WORK -> s.stopWork()
            LiveAct.END -> s.end()
            LiveAct.GIVE_BACK -> s.handBack()
            LiveAct.RESUME -> s.resume()
            LiveAct.TO_FRONT -> {
                s.takeOver()
                mine.show()
            }
            LiveAct.AGAIN -> start(this)
            LiveAct.SUMMARY -> {
                startActivity(Intent(this, LiveSummaryActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                stopSelf()
            }
            LiveAct.CLOSE -> stopSelf()
        }
    }

    private fun allow(card: ApprovalCenter.Pending) {
        if (ApprovalLook.needsBiometric(ApprovalLook.kind(card.tool))) startActivity(LiveFingerActivity.intent(this, card.id)) else app.approvals.resolve(card.id, true)
    }

    private fun notification(): Notification {
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel(CHANNEL_ID, getString(R.string.live_channel), NotificationManager.IMPORTANCE_LOW))
        val end =
            PendingIntent.getService(
                this,
                0,
                Intent(this, LiveService::class.java).setAction(ACTION_END),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_clavent)
            .setContentTitle(getString(R.string.live_notice))
            .setContentText(getString(R.string.live_notice_sub))
            .setOngoing(true)
            .addAction(0, getString(R.string.live_end), end)
            .build()
    }

    companion object {
        private const val CHANNEL_ID = "live"
        private const val NOTIFICATION_ID = 4_733
        private const val ACTION_START = "dev.clavent.live.START"
        private const val ACTION_END = "dev.clavent.live.END"
        private const val TICK_MS = 1_000L
        private const val GOODBYE_MS = 30_000L
        private const val WORK_LINGERS_MS = 8_000L
        private const val PICTURE_WIDTH = 540

        /** Opens a talk; the caller has a screen in front and both permissions ([LiveTalk.canStart]). */
        fun start(context: Context) {
            runCatching { context.startForegroundService(Intent(context, LiveService::class.java).setAction(ACTION_START)) }
                .onFailure { DiagLog.error("live", "start failed", it) }
        }
    }
}
