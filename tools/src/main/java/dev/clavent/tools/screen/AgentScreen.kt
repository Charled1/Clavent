package dev.clavent.tools.screen

import android.content.ComponentName
import android.content.Context
import android.hardware.display.DisplayManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.view.Display
import dev.clavent.diag.DiagLog
import dev.clavent.shizuku.ShizukuShell
import dev.clavent.shizuku.ShizukuState
import dev.clavent.tools.R
import dev.clavent.tools.notify.PhoneNotificationListener
import dev.clavent.tools.system.ShellDisplayTarget
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The background screen (ADR-0012): a virtual display created through Shizuku where Claude opens and uses apps while the
 * user keeps using the phone. The user can bring the app to the front to take over, and send it back.
 * Modelled on Dsh-Android's "agent screen".
 */
class AgentScreen(private val context: Context) : ShellDisplayTarget {
    private val mutex = Mutex()

    /** The live background display, if created. */
    private val _displayId = MutableStateFlow<Int?>(null)
    val displayId: StateFlow<Int?> = _displayId

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError

    /** An app (not a launcher) is running on the background display; else the tools look at the user's screen. */
    private val _occupied = MutableStateFlow(false)
    val occupied: StateFlow<Boolean> = _occupied

    @Volatile private var checkedAt = 0L

    /** The app on the background display whose audio is denied (M-11), on disk so a crash cannot leave it silent (8.1). */
    private val mutes =
        MuteLedger(File(context.filesDir, "agent-muted.txt")) { cmd ->
            val r = ShizukuShell.exec(cmd, 5_000)
            r.code to r.output
        }

    /**
     * Set only inside a tool call that asked for the user's own screen (screen=user), per
     * coroutine (G1/O-5) — a concurrent call neither sees nor clears another call's forcing.
     */
    private val forceUserThreads = ForceUserThreads()

    /**
     * The current turn came from the bubble/quick chat, i.e. it is about the app the user is in: look at their screen
     * until Claude starts background work in this turn (an app opened on the background screen). Cleared at turn end.
     */
    @Volatile var userScreenTurn = false

    /** True after a start() that kept the app on the user's screen because they were looking at it. */
    @Volatile var lastStartOnUserScreen = false

    /** During a live talk the user may want to watch: apps then open on their own screen. */
    @Volatile var keepInFront = false

    /** Where screen tools act right now (see [targetDisplay]). There is no user switch: the app's place decides. */
    fun target(): Int = targetDisplay(forceUserThreads.active, userScreenTurn, _occupied.value, _displayId.value)

    /** Package the user is looking at on their own screen (not ours, not the launcher), from the task list. */
    suspend fun userApp(): String? =
        ShizukuShell.tasks()
            .firstOrNull { it.displayId == Display.DEFAULT_DISPLAY && it.visible == 1 && isApp(it.packageName) }
            ?.packageName

    val onBackground get() = target() != Display.DEFAULT_DISPLAY

    /** Re-checks what runs on the background display, at most every 2 s (called before each screen tool). */
    suspend fun refresh(force: Boolean = false): Unit =
        mutex.withLock {
            val id = _displayId.value
            if (id == null) {
                _occupied.value = false
                unmute()
                return
            }
            val now = SystemClock.elapsedRealtime()
            if (!force && now - checkedAt < 2_000) return
            checkedAt = now
            val was = _occupied.value
            val app =
                if (alive(id)) ShizukuShell.tasks().firstOrNull { it.displayId == id && isApp(it.packageName) } else null
            val hasApp = app != null
            _occupied.value = hasApp
            // While an app works behind the user, it must not play audio over them (M-11); restored the moment it leaves.
            if (app?.packageName != mutes.muted()) {
                unmute()
                if (app != null) {
                    runCatching { mutes.mute(app.packageName) }
                        .onSuccess { if (it) DiagLog.log(TAG, "muted ${app.packageName} on the background screen") }
                        .onFailure { DiagLog.error(TAG, "appops PLAY_AUDIO deny failed", it) }
                }
            }
            if (was != hasApp) {
                DiagLog.log(
                    TAG,
                    if (hasApp) "Tools follow the background screen" else "Background screen empty, tools follow the user's screen",
                )
            }
        }

    /** Runs [block] against the user's screen even while an app is open on the background screen. */
    suspend fun <T> onUserScreen(block: suspend () -> T): T = withContext(forceUserThreads.element()) { block() }

    private fun isApp(pkg: String) = pkg.isNotBlank() && pkg !in skipPackages && !pkg.contains("launcher")

    /** Creates the display on first use; null when Shizuku or the device does not allow it. */
    override suspend fun ensure(): Int? =
        mutex.withLock {
            _displayId.value?.let { id -> if (alive(id)) return id }
            if (ShizukuShell.refresh() != ShizukuState.READY) {
                _lastError.value = context.getString(R.string.bg_err_shizuku)
                return null
            }
            val m = context.resources.displayMetrics
            val (id, error) =
                runCatching { ShizukuShell.createDisplay(m.widthPixels, m.heightPixels, m.densityDpi) }
                    .getOrElse { -1 to it.message }
            if (id < 0) {
                _lastError.value = error ?: context.getString(R.string.bg_err_display)
                DiagLog.error(TAG, "createDisplay failed: $error")
                return null
            }
            DiagLog.log(TAG, "Background display $id created (${m.widthPixels}x${m.heightPixels})")
            _lastError.value = null
            _displayId.value = id
            id
        }

    private fun alive(id: Int) = context.getSystemService(DisplayManager::class.java).getDisplay(id) != null

    /**
     * Starts an activity on the background display; [amArgs] is the `am start` intent part (already shell-quoted).
     * An app the user is looking at on their own screen stays THERE (the tools then work on the user's screen);
     * everything else opens on the background display. An app already running keeps its task (no clearing, so
     * drafts survive): if Android brought it up on the user's screen and the user is not looking at it, it is
     * moved to the background display.
     */
    suspend fun start(
        amArgs: String,
        pkg: String?,
    ): Boolean {
        // The user's rule: never steal the app they are watching to the background; work on their screen instead.
        val userSees = keepInFront || (pkg != null && pkg != context.packageName && userSeesApp(pkg, ShizukuShell.tasks()))
        val id = if (userSees) Display.DEFAULT_DISPLAY else ensure() ?: return false
        val r = ShizukuShell.exec("am start --display $id $amArgs", 15_000)
        DiagLog.log(TAG, "am start on $id: ${r.code} ${r.output.trim().take(200)}")
        if (r.code != 0 || r.output.contains("Error:", ignoreCase = true)) return false
        lastStartOnUserScreen = userSees
        if (pkg != null && pkg != context.packageName && !userSees) synchronized(launched) { launched += pkg }
        if (pkg != null && pkg != context.packageName && !userSees) {
            delay(400)
            val rows = ShizukuShell.tasks()
            if (rows.none { it.packageName == pkg && it.displayId == id }) {
                rows.firstOrNull { it.packageName == pkg && it.displayId == Display.DEFAULT_DISPLAY && it.visible != 1 }
                    ?.let { ShizukuShell.moveTask(it.taskId, id) }
            }
        }
        refresh(force = true)
        // Claude chose to work in the background: from here on the tools follow that app, even in a bubble turn.
        userScreenTurn = false
        return true
    }

    suspend fun launchPackage(pkg: String): Boolean {
        val comp =
            ShizukuShell.exec("cmd package resolve-activity --brief -c android.intent.category.LAUNCHER ${quote(pkg)} | tail -n 1", 10_000)
                .output.trim().takeIf { '/' in it } ?: return false
        return start("-n ${quote(comp)}", pkg)
    }

    suspend fun openUri(
        uri: String,
        pkg: String?,
    ): Boolean = start("-a android.intent.action.VIEW -d ${quote(uri)}" + (pkg?.let { " -p ${quote(it)}" } ?: ""), pkg)

    /** Task last handed to the user, so "send back" returns that one even while our chat is on top. */
    @Volatile private var handedOver: Int? = null

    /** Moves the background screen's top app to the user's screen so they can take over. */
    suspend fun bringToFront(): Boolean {
        val id = _displayId.value ?: return false
        val task = ShizukuShell.tasks().firstOrNull { it.displayId == id && it.packageName.isNotBlank() } ?: return false
        return ShizukuShell.moveTask(task.taskId, Display.DEFAULT_DISPLAY).also {
            if (it) {
                ScreenHandover.shared.take()
                handedOver = task.taskId
            }
            DiagLog.log(TAG, "Brought ${task.packageName} to front: $it")
            refresh(force = true)
        }
    }

    /**
     * Sends an app from the user's screen to the background screen so Claude can keep working on it: the one handed over
     * earlier if it is still there, else the most recent app (not us, not the launcher). Our chat may be on top meanwhile.
     */
    suspend fun sendToBack(): Boolean {
        val id = ensure() ?: return false
        val rows = ShizukuShell.tasks().filter { it.displayId == Display.DEFAULT_DISPLAY && it.packageName.isNotBlank() }
        val task =
            rows.firstOrNull { it.taskId == handedOver }
                ?: rows.firstOrNull { it.packageName !in skipPackages && !it.packageName.contains("launcher") }
                ?: return false
        return ShizukuShell.moveTask(task.taskId, id).also {
            if (it) {
                ScreenHandover.shared.resume()
                handedOver = null
            }
            DiagLog.log(TAG, "Sent ${task.packageName} to background: $it")
            refresh(force = true)
        }
    }

    private val skipPackages =
        setOf(context.packageName, "com.miui.home", "com.android.systemui", "com.google.android.apps.nexuslauncher", "android")

    suspend fun frame(maxWidth: Int): ByteArray? = _displayId.value?.let { ShizukuShell.captureDisplay(it, maxWidth) }

    private val launched = mutableSetOf<String>()

    /** Release only our virtual display. Android destroys its activities on removal. Never pull a
     * visible task back from the phone or force-stop a package shared with the user's display. */
    suspend fun endTurn(
        expected: Int,
        inUse: () -> Boolean,
    ): Boolean =
        mutex.withLock {
            if (expected != _displayId.value || expected == Display.DEFAULT_DISPLAY || inUse()) return true
            val opened = synchronized(launched) { launched.toSet() }
            if (alive(expected)) {
                if (opened.isNotEmpty()) {
                    runCatching {
                        val rows = ShizukuShell.tasks()
                        val players = TaskEndPolicy.toPause(expected, rows, opened, handedOver, playingPackages())
                        for (pkg in players) if (!inUse()) pause(pkg)
                    }.onFailure { DiagLog.error(TAG, "background media pause failed", it) }
                }
                if (inUse()) return true
                val result = ShizukuShell.releaseDisplay(expected)
                if (result.isFailure && alive(expected)) {
                    DiagLog.error(TAG, "could not release display $expected", result.exceptionOrNull()!!)
                    return false
                }
            }
            _occupied.value = false
            _displayId.value = null
            handedOver = null
            checkedAt = 0L
            synchronized(launched) { launched.clear() }
            unmute()
            DiagLog.log(TAG, "Released idle background display $expected")
            true
        }

    /** Media sessions need notification access; without it nothing is paused. */
    private fun controllers(): List<MediaController> =
        runCatching {
            context.getSystemService(MediaSessionManager::class.java).getActiveSessions(
                ComponentName(context, PhoneNotificationListener::class.java),
            )
        }.getOrNull().orEmpty()

    private fun playingPackages(): Set<String> = controllers().filter { it.playbackState?.state == PlaybackState.STATE_PLAYING }.map { it.packageName }.toSet()

    private fun pause(pkg: String): Boolean = controllers().filter { it.packageName == pkg }.onEach { it.transportControls.pause() }.isNotEmpty()

    /** At start-up: a mute left by a dead process is restored, unless a background screen already exists again. */
    suspend fun restoreLeftover() {
        if (_displayId.value == null) unmute()
    }

    /** Restores audio for the app muted on the background screen, if any (M-11). */
    private suspend fun unmute() {
        runCatching { mutes.unmute() }
            .onSuccess { pkg -> if (pkg != null) DiagLog.log(TAG, "unmuted $pkg") }
            .onFailure { DiagLog.error(TAG, "appops PLAY_AUDIO restore failed", it) }
    }

    companion object {
        private const val TAG = "agentscreen"

        fun quote(s: String) = "'" + s.replace("'", "'\\''") + "'"

        /**
         * The background display only while an app works there and the turn is not about the user's own screen
         * (bubble turn, or a call with screen=user). An empty background screen means the user's screen.
         */
        fun targetDisplay(
            forceUser: Boolean,
            userScreenTurn: Boolean,
            occupied: Boolean,
            displayId: Int?,
        ): Int = if (forceUser || userScreenTurn || !occupied || displayId == null) Display.DEFAULT_DISPLAY else displayId

        /** The status strip (preview, bring to front) is shown only while an app works on the background display. */
        fun stripVisible(
            displayId: Int?,
            occupied: Boolean,
        ): Boolean = displayId != null && occupied

        fun userSeesApp(
            pkg: String?,
            rows: List<ShizukuShell.TaskRow>,
        ): Boolean = pkg != null && rows.any { it.packageName == pkg && it.displayId == Display.DEFAULT_DISPLAY && it.visible == 1 }
    }
}
