package dev.clavent.shizuku

import android.content.ComponentName
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.IBinder
import dev.clavent.diag.DiagLog
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import rikka.shizuku.Shizuku

data class ShellResult(val code: Int, val output: String)

/**
 * Whether an `enabled_accessibility_services` entry names the same service as [component]: the wizard writes
 * the short class form ("pkg/.tools.screen.X") and the guard passes the full one ("pkg/pkg.tools.screen.X");
 * both spellings of ours must be recognized, or the list keeps a duplicate and the binding churns.
 */
internal fun isOurService(
    entry: String,
    component: String,
): Boolean {
    if ('/' !in entry) return false // not a component entry at all; leave it alone
    val pkg = entry.substringBefore('/')
    val entryClass = entry.substringAfter('/')
    val full = if (entryClass.startsWith(".")) pkg + entryClass else entryClass
    return full.equals(component.substringAfter('/'), ignoreCase = true)
}

enum class ShizukuState { NOT_RUNNING, NO_PERMISSION, READY, UNSUPPORTED }

/**
 * The host app's BuildConfig values for the Shizuku user-service args. Kept apart from the
 * singleton so the not-configured-yet failure is testable: [requireApplicationId] throws
 * until [configure] has supplied a non-blank id, instead of letting an early access cache
 * an empty ComponentName forever.
 */
internal class ShellArgsConfig {
    @Volatile private var applicationId: String = ""

    @Volatile var debuggable: Boolean = false
        private set

    @Volatile var versionCode: Int = 0
        private set

    fun configure(
        applicationId: String,
        debuggable: Boolean,
        versionCode: Int,
    ) {
        this.applicationId = applicationId
        this.debuggable = debuggable
        this.versionCode = versionCode
    }

    fun requireApplicationId(): String {
        check(applicationId.isNotBlank()) {
            "ShizukuShell.configure(...) must be called before the Shizuku shell service is used"
        }
        return applicationId
    }
}

/** Shell-user (uid 2000) commands through Shizuku's user service, following Dsh-Android's approach (ADR-0003). */
object ShizukuShell : PrivilegedShell {
    private const val PERMISSION_REQUEST = 4242
    private const val ANSWER_MS = 60_000L
    private val mutex = Mutex()

    @Volatile private var service: IShellService? = null

    private val _state = MutableStateFlow(ShizukuState.NOT_RUNNING)
    val state: StateFlow<ShizukuState> = _state

    // G2/A1 seam: the host app passes its BuildConfig values in configure() before init(),
    // so :shizuku needs no app BuildConfig on its compile classpath.
    private val shellArgsConfig = ShellArgsConfig()
    private var cachedArgs: Shizuku.UserServiceArgs? = null

    fun configure(
        applicationId: String,
        debuggable: Boolean,
        versionCode: Int,
    ) {
        synchronized(this) {
            shellArgsConfig.configure(applicationId, debuggable, versionCode)
            cachedArgs = null
        }
    }

    /**
     * Built on first use after [configure]; asking before that throws (see [ShellArgsConfig])
     * rather than caching an empty ComponentName, and [configure] drops the cached copy.
     */
    private val args: Shizuku.UserServiceArgs
        get() =
            synchronized(this) {
                cachedArgs
                    ?: Shizuku.UserServiceArgs(
                        ComponentName(shellArgsConfig.requireApplicationId(), ShellUserService::class.java.name),
                    ).daemon(false).processNameSuffix("shell").debuggable(shellArgsConfig.debuggable)
                        .version(shellArgsConfig.versionCode)
                        .also { cachedArgs = it }
            }

    fun init() {
        Shizuku.addBinderReceivedListenerSticky { refresh() }
        Shizuku.addBinderDeadListener {
            service = null
            refresh()
        }
        Shizuku.addRequestPermissionResultListener { code, _ -> if (code == PERMISSION_REQUEST) refresh() }
    }

    fun refresh(): ShizukuState {
        val s =
            when {
                !Shizuku.pingBinder() -> ShizukuState.NOT_RUNNING
                Shizuku.isPreV11() || Shizuku.getVersion() < 11 -> ShizukuState.UNSUPPORTED
                Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED -> ShizukuState.NO_PERMISSION
                else -> ShizukuState.READY
            }
        _state.value = s
        return s
    }

    fun requestPermission() {
        if (Shizuku.pingBinder() && Shizuku.checkSelfPermission() != PackageManager.PERMISSION_GRANTED) {
            Shizuku.requestPermission(PERMISSION_REQUEST)
        }
    }

    /** Asks in Shizuku's own window and waits for the answer; true once the shell may be used. */
    suspend fun askPermission(): Boolean {
        if (refresh() != ShizukuState.NO_PERMISSION) return _state.value == ShizukuState.READY
        val answer = CompletableDeferred<Unit>()
        val heard = Shizuku.OnRequestPermissionResultListener { code, _ -> if (code == PERMISSION_REQUEST) answer.complete(Unit) }
        Shizuku.addRequestPermissionResultListener(heard)
        try {
            requestPermission()
            withTimeoutOrNull(ANSWER_MS) { answer.await() }
        } finally {
            Shizuku.removeRequestPermissionResultListener(heard)
        }
        return refresh() == ShizukuState.READY
    }

    private suspend fun service(): IShellService =
        mutex.withLock {
            service?.takeIf { it.asBinder().pingBinder() }?.let { return it }
            check(
                refresh() == ShizukuState.READY,
            ) { "Shizuku is not ready (${_state.value}). Ask the user to start Shizuku and allow Clavent." }
            val deferred = CompletableDeferred<IShellService>()
            val conn =
                object : ServiceConnection {
                    override fun onServiceConnected(
                        name: ComponentName?,
                        binder: IBinder?,
                    ) {
                        if (binder != null && binder.pingBinder()) deferred.complete(IShellService.Stub.asInterface(binder))
                    }

                    override fun onServiceDisconnected(name: ComponentName?) {
                        service = null
                    }
                }
            withContext(Dispatchers.Main) { Shizuku.bindUserService(args, conn) }
            withTimeoutOrNull(30_000) { deferred.await() }?.also { service = it } ?: run {
                withContext(Dispatchers.Main) { runCatching { Shizuku.unbindUserService(args, conn, true) } }
                error("The Shizuku shell service did not start within 30 s; try again.")
            }
        }

    suspend fun createDisplay(
        width: Int,
        height: Int,
        dpi: Int,
    ): Pair<Int, String?> =
        withContext(Dispatchers.IO) {
            val s = service()
            val id = s.createDisplay(width, height, dpi)
            id to if (id < 0) s.lastDisplayError() else null
        }

    suspend fun releaseDisplay(id: Int) = withContext(Dispatchers.IO) { runCatching { service().releaseDisplay(id) } }

    suspend fun captureDisplay(
        id: Int,
        maxWidth: Int,
    ): ByteArray? =
        withContext(Dispatchers.IO) {
            runCatching { service().captureDisplay(id, maxWidth) }.getOrNull()
        }

    data class TaskRow(val taskId: Int, val displayId: Int, val packageName: String, val visible: Int)

    suspend fun tasks(): List<TaskRow> =
        withContext(Dispatchers.IO) {
            runCatching { service().tasks() }.getOrNull().orEmpty().lineSequence().mapNotNull { l ->
                val p = l.split('\t')
                if (p.size < 4) {
                    null
                } else {
                    TaskRow(
                        p[0].toIntOrNull() ?: return@mapNotNull null,
                        p[1].toIntOrNull() ?: 0,
                        p[2],
                        p[3].toIntOrNull() ?: -1,
                    )
                }
            }.toList()
        }

    suspend fun moveTask(
        taskId: Int,
        displayId: Int,
    ): Boolean =
        withContext(Dispatchers.IO) {
            runCatching { service().moveTask(taskId, displayId) }.getOrDefault(false)
        }

    override suspend fun exec(
        cmd: String,
        timeoutMs: Long,
    ): ShellResult =
        withContext(Dispatchers.IO) {
            val raw = service().exec(cmd, timeoutMs)
            ShellResult(raw.substringBefore('\n').toIntOrNull() ?: -1, raw.substringAfter('\n'))
        }

    /**
     * Re-adds our accessibility service when another app rewrote the enabled list without it (seen with DSH).
     * Appends; never removes other services. Returns true when it had to add it back.
     */
    suspend fun ensureAccessibility(component: String): Boolean {
        if (refresh() != ShizukuState.READY) return false
        val current =
            exec("settings get secure enabled_accessibility_services", 5_000).output.trim()
                .takeUnless { it == "null" }.orEmpty()
        val entries = current.split(':').filter { it.isNotBlank() }
        // One service can sit in the list under two spellings (the wizard writes "pkg/.tools.screen...",
        // the guard passes the full form). Both mean us, and duplicates churn the binding until the service
        // drops mid-turn (seen 2026-11-18), so every spelling of ours goes and only the canonical one returns.
        val others = entries.filterNot { isOurService(it, component) }
        if (others.size != entries.size) {
            exec("settings put secure enabled_accessibility_services '${others.joinToString(":").ifEmpty { "null" }}'", 5_000)
            delay(500)
        }
        val next = (others + component).joinToString(":")
        exec("settings put secure enabled_accessibility_services '$next'", 5_000)
        exec("settings put secure accessibility_enabled 1", 5_000)
        DiagLog.log("shizuku", "Re-added accessibility service (list had: ${entries.joinToString()})")
        return true
    }

    /**
     * One-time settings that keep proot jobs and the app alive with the screen off (ADR-0005).
     * Run only when the user presses the button; returns a per-command report.
     */
    suspend fun applyKeepAlive(packageName: String): String {
        val cmds =
            listOf(
                "settings put global settings_enable_monitor_phantom_procs false",
                "device_config set_sync_disabled_for_tests persistent",
                "device_config put activity_manager max_phantom_processes 2147483647",
                "dumpsys deviceidle whitelist +$packageName",
                "cmd appops set $packageName RUN_ANY_IN_BACKGROUND allow",
                "cmd appops set $packageName RUN_IN_BACKGROUND allow",
            )
        val lines = mutableListOf<String>()
        for (c in cmds) {
            val r =
                try {
                    exec(c, 10_000)
                } catch (e: Exception) {
                    ShellResult(-1, e.message.orEmpty())
                }
            lines += "${if (r.code == 0) "OK" else "FAIL(${r.code})"} $c" +
                "${r.output.trim().takeIf { it.isNotEmpty() }?.let { " → $it" } ?: ""}"
        }
        return lines.joinToString("\n").also { DiagLog.log("shizuku", "keep-alive:\n$it") }
    }
}
