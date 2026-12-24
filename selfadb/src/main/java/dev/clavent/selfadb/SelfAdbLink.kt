package dev.clavent.selfadb

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import dev.clavent.diag.DiagLog
import dev.clavent.shizuku.PrivilegedShell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

enum class SelfAdbState { UNSUPPORTED, UNPAIRED, PAIRING, PAIRED, FAILED }

/** Outcome of the explicit one-time WRITE_SECURE_SETTINGS grant, surfaced to the setup UI. */
enum class SelfAdbGrantState { UNKNOWN, GRANTING, GRANTED, FAILED }

/** Only ASCII digits survive: pairing codes are typed digits, and other Unicode digits would never match adbd. */
internal fun sanitizePairingCode(rawCode: String): String = rawCode.filter { it in '0'..'9' }

/**
 * The self-ADB link facade (ADR-0063): owns the wrapped adb key, the pairing/connect discovery, the live
 * connection, and the boot-time re-enable of wireless debugging. Configured once from the Application;
 * the receivers call into the same process-wide instance. Nothing here is reachable from agent tools —
 * tools only see the fallback [PrivilegedShells] door, which is Hardline/Policy checked before exec.
 * The one exception is [grantWriteSecureSettings]: a fixed internal command run only on the user's
 * explicit setup tap (see WriteSecureSettingsGrant for why it is exempt from the model Hardline path).
 *
 * No file I/O happens on the caller's thread: [configure] loads the paired/enabled flags on the IO
 * scope and the public getters serve the cached values, so main-thread callers never stat the key dir.
 */
object SelfAdbLink {
    const val KEY_DIR_NAME = "self-adb"
    const val KEY_FILE_NAME = "adb-key.bin"

    private const val TAG = "selfadb"
    private const val GRANT_TIMEOUT_MS = 10_000L
    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val WIFI_AWAIT_TIMEOUT_MS = 30_000L
    private const val CONNECT_MAX_ATTEMPTS = 4
    private const val CONNECT_BACKOFF_BASE_MS = 1_000L
    private const val CONNECT_BACKOFF_MAX_MS = 30_000L
    private const val MIN_PAIRING_CODE_LENGTH = 4

    private val _state = MutableStateFlow(SelfAdbState.UNPAIRED)
    val state: StateFlow<SelfAdbState> = _state

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled

    private val _grantState = MutableStateFlow(SelfAdbGrantState.UNKNOWN)
    val grantState: StateFlow<SelfAdbGrantState> = _grantState

    // Background work must never reach the process uncaught handler, and a failure while pairing must
    // end in the terminal FAILED state instead of leaving the UI stuck in PAIRING.
    private val scope =
        CoroutineScope(
            SupervisorJob() + Dispatchers.IO +
                CoroutineExceptionHandler { _, failure ->
                    if (failure !is CancellationException) {
                        DiagLog.log(TAG, "self-ADB background work failed: ${failure.javaClass.simpleName}")
                        if (_state.value == SelfAdbState.PAIRING) _state.value = SelfAdbState.FAILED
                    }
                },
        )

    @Volatile private var appContext: Context? = null

    @Volatile private var store: SelfAdbStore? = null

    @Volatile private var sharedAudit: ((String) -> Unit)? = null

    @Volatile private var pairedCache = false

    @Volatile private var enabledCache = true

    private val loadGeneration = AtomicInteger(0)
    private val pairingActive = AtomicBoolean(false)
    private val connectPolicy =
        ConnectRetryPolicy(CONNECT_MAX_ATTEMPTS, CONNECT_BACKOFF_BASE_MS, CONNECT_BACKOFF_MAX_MS)

    private var liveConnection: AdbConnection? = null

    /** The shell behind the fallback door; created lazily against the live connection. */
    val shell: PrivilegedShell = AdbWirelessShell { connection() }

    /**
     * Wires the (application-scoped) context and, when given, the app's shared audit writer.
     * The paired/enabled flags are loaded on the IO scope, never by stat-ing files on this thread.
     */
    fun configure(
        context: Context,
        auditWriter: ((String) -> Unit)? = null,
    ) {
        appContext = context.applicationContext
        if (auditWriter != null) sharedAudit = auditWriter
        val currentStore = SelfAdbStore(context.applicationContext)
        store = currentStore
        val generation = loadGeneration.incrementAndGet()
        if (!PrivilegedShells.isSupported(Build.VERSION.SDK_INT)) _state.value = SelfAdbState.UNSUPPORTED
        scope.launch {
            val pairedNow = currentStore.isPaired()
            val enabledNow = currentStore.isEnabled()
            if (generation == loadGeneration.get()) {
                pairedCache = pairedNow
                enabledCache = enabledNow
                _enabled.value = enabledNow
                if (_state.value != SelfAdbState.PAIRING) {
                    _state.value =
                        when {
                            !PrivilegedShells.isSupported(Build.VERSION.SDK_INT) -> SelfAdbState.UNSUPPORTED
                            pairedNow -> SelfAdbState.PAIRED
                            else -> SelfAdbState.UNPAIRED
                        }
                }
                val permissionGranted =
                    runCatching {
                        context.applicationContext.checkSelfPermission(
                            Manifest.permission.WRITE_SECURE_SETTINGS,
                        ) == PackageManager.PERMISSION_GRANTED
                    }.getOrDefault(false)
                if (permissionGranted && _grantState.value != SelfAdbGrantState.GRANTING) {
                    _grantState.value = SelfAdbGrantState.GRANTED
                }
            }
        }
    }

    /** Cached paired flag (loaded off the main thread by [configure] and the IO paths below). */
    val paired: Boolean get() = pairedCache

    /** Cached enable switch; false means the ADB path is off while the pairing itself is kept. */
    val isEnabled: Boolean get() = enabledCache

    /**
     * The settings switch (ADR-0063 item 11): disabling closes the live link and stops the ADB path
     * from being selected, but keeps the key, the paired marker, and the cached port.
     */
    fun setEnabled(enabled: Boolean) {
        enabledCache = enabled
        _enabled.value = enabled
        loadGeneration.incrementAndGet()
        if (!enabled) {
            synchronized(this@SelfAdbLink) {
                liveConnection?.close()
                liveConnection = null
            }
        }
        val currentStore = store
        if (currentStore != null) {
            scope.launch {
                runCatching { currentStore.setEnabled(enabled) }
                    .onFailure { failure ->
                        DiagLog.log(TAG, "saving self-ADB enabled=$enabled failed: ${failure.javaClass.simpleName}")
                    }
            }
        }
        if (_state.value != SelfAdbState.PAIRING) {
            _state.value =
                when {
                    !PrivilegedShells.isSupported(Build.VERSION.SDK_INT) -> SelfAdbState.UNSUPPORTED
                    pairedCache -> SelfAdbState.PAIRED
                    else -> SelfAdbState.UNPAIRED
                }
        }
    }

    /**
     * Moves to PAIRING in advance of the code submission (the notification's RemoteInput waits for the
     * user to type while the system dialog is open). Submissions are only accepted from this state.
     */
    fun beginPairingCodeEntry(): Boolean {
        var begun = false
        if (!PrivilegedShells.isSupported(Build.VERSION.SDK_INT)) {
            _state.value = SelfAdbState.UNSUPPORTED
        } else if (enabledCache) {
            _state.value = SelfAdbState.PAIRING
            begun = true
        }
        return begun
    }

    /** Fire-and-forget pairing for the notification RemoteInput receiver; ignores codes outside PAIRING. */
    fun submitPairingCode(rawCode: String): Boolean {
        val code = sanitizePairingCode(rawCode)
        val accepted =
            _state.value == SelfAdbState.PAIRING &&
                code.length >= MIN_PAIRING_CODE_LENGTH &&
                pairingActive.compareAndSet(false, true)
        if (accepted) {
            scope.launch {
                val result = runCatching { pairWithCode(code) }
                result.onFailure { failure ->
                    if (failure is CancellationException) throw failure
                    DiagLog.log(TAG, "pairing failed: ${failure.javaClass.simpleName}")
                    if (_state.value == SelfAdbState.PAIRING) _state.value = SelfAdbState.FAILED
                }
                pairingActive.set(false)
            }
        }
        return accepted
    }

    /**
     * Boot path (ADR-0063 item 7): wait until Wi-Fi is available, then turn wireless debugging back on
     * with the bounded two-attempt write. Runs on the IO scope, so its file checks stay off main.
     */
    fun onBootCompleted() {
        scope.launch {
            val context = appContext ?: return@launch
            val currentStore = store ?: return@launch
            if (!PrivilegedShells.isSupported(Build.VERSION.SDK_INT)) return@launch
            val pairedNow = currentStore.isPaired()
            val enabledNow = currentStore.isEnabled()
            pairedCache = pairedNow
            enabledCache = enabledNow
            _enabled.value = enabledNow
            if (!pairedNow || !enabledNow) return@launch
            val written =
                BootWifiReenable.run(
                    awaitWifi = { WifiDebuggingBoot.awaitWifi(context, WIFI_AWAIT_TIMEOUT_MS) },
                    writeWifiEnabled = { WifiDebuggingBoot.writeEnabled(context) },
                    sleep = { delay(it) },
                )
            DiagLog.log(TAG, "boot wireless debugging re-enable: $written")
        }
    }

    /**
     * Pairs with [code] (ASCII digits only). Always ends in a terminal state: PAIRED on success, FAILED
     * (or UNSUPPORTED) on any failure — never left in PAIRING. The WRITE_SECURE_SETTINGS grant does not
     * run here; the user starts it explicitly from setup once a connect link exists.
     */
    suspend fun pairWithCode(code: String): Boolean =
        withContext(Dispatchers.IO) {
            pairingActive.set(true)
            try {
                val safeCode = sanitizePairingCode(code)
                val supported = PrivilegedShells.isSupported(Build.VERSION.SDK_INT)
                if (!supported) {
                    _state.value = SelfAdbState.UNSUPPORTED
                    return@withContext false
                }
                if (safeCode.length < MIN_PAIRING_CODE_LENGTH) {
                    _state.value = SelfAdbState.FAILED
                    return@withContext false
                }
                val context = appContext
                val currentStore = store
                if (context == null || currentStore == null) {
                    _state.value = SelfAdbState.FAILED
                    return@withContext false
                }
                if (!currentStore.isEnabled()) {
                    enabledCache = false
                    _enabled.value = false
                    _state.value = if (pairedCache) SelfAdbState.PAIRED else SelfAdbState.UNPAIRED
                    return@withContext false
                }
                _state.value = SelfAdbState.PAIRING
                val pairedNow = PairingAttempt.run(context, currentStore, safeCode)
                if (pairedNow) {
                    currentStore.markPaired()
                    pairedCache = true
                    _state.value = SelfAdbState.PAIRED
                } else {
                    _state.value = SelfAdbState.FAILED
                }
                pairedNow
            } finally {
                pairingActive.set(false)
                if (_state.value == SelfAdbState.PAIRING) _state.value = SelfAdbState.FAILED
            }
        }

    /**
     * The explicit one-time grant, from the setup button only: proves a connect link first, retries
     * once, then surfaces the outcome in [grantState] and in the shared audit log. See
     * WriteSecureSettingsGrant for the fixed command and its Hardline exemption.
     */
    suspend fun grantWriteSecureSettings(): Boolean =
        withContext(Dispatchers.IO) {
            val context = appContext
            val currentStore = store
            val supported = PrivilegedShells.isSupported(Build.VERSION.SDK_INT)
            if (context == null || currentStore == null || !supported) {
                _grantState.value = SelfAdbGrantState.FAILED
                return@withContext false
            }
            val pairedNow = currentStore.isPaired()
            val enabledNow = currentStore.isEnabled()
            pairedCache = pairedNow
            enabledCache = enabledNow
            _enabled.value = enabledNow
            if (!pairedNow || !enabledNow) {
                _grantState.value = SelfAdbGrantState.FAILED
                return@withContext false
            }
            val alreadyGranted =
                runCatching {
                    context.checkSelfPermission(
                        Manifest.permission.WRITE_SECURE_SETTINGS,
                    ) == PackageManager.PERMISSION_GRANTED
                }.getOrDefault(false)
            if (alreadyGranted) {
                _grantState.value = SelfAdbGrantState.GRANTED
                return@withContext true
            }
            val command =
                try {
                    WriteSecureSettingsGrant.commandFor(context.packageName)
                } catch (failure: CancellationException) {
                    throw failure
                } catch (failure: IllegalArgumentException) {
                    DiagLog.log(TAG, "grant command rejected: ${failure.javaClass.simpleName}")
                    _grantState.value = SelfAdbGrantState.FAILED
                    runCatching {
                        sharedAudit?.invoke(
                            "self-ADB WRITE_SECURE_SETTINGS grant rejected: invalid package name -> exit -1",
                        )
                    }
                    return@withContext false
                }

            fun auditAttempt(code: Int) {
                runCatching {
                    sharedAudit?.invoke("self-ADB WRITE_SECURE_SETTINGS grant via own shell: $command -> exit $code")
                }
            }
            _grantState.value = SelfAdbGrantState.GRANTING
            try {
                val code =
                    WriteSecureSettingsGrant.attemptGrant(
                        ensureLink = { connection() },
                        execOnce = { shell.exec(command, GRANT_TIMEOUT_MS) },
                    )
                val granted = code == 0
                _grantState.value = if (granted) SelfAdbGrantState.GRANTED else SelfAdbGrantState.FAILED
                auditAttempt(code)
                DiagLog.log(TAG, "WRITE_SECURE_SETTINGS grant via own shell: $code")
                granted
            } finally {
                if (_grantState.value == SelfAdbGrantState.GRANTING) _grantState.value = SelfAdbGrantState.FAILED
            }
        }

    /**
     * The live connection, reconnecting with capped exponential backoff when it drops (ADR-0063
     * item 10); the streak resets on success, so the next drop starts at the base delay again.
     */
    suspend fun connection(): AdbConnection =
        withContext(Dispatchers.IO) {
            val context = appContext ?: throw IOException("self-ADB is not configured")
            val currentStore = store ?: throw IOException("self-ADB is not configured")
            val live =
                synchronized(this@SelfAdbLink) {
                    liveConnection?.takeIf { !it.isClosed }
                }
            if (live != null) return@withContext live
            val enabledNow = currentStore.isEnabled()
            enabledCache = enabledNow
            _enabled.value = enabledNow
            if (!enabledNow) throw IOException("self-ADB is disabled in settings")
            val tls =
                PairingAttempt.tlsOrNull(currentStore)
                    ?: throw IOException("self-ADB key is unreadable; re-pair after forgetting")
            withConnectRetry(connectPolicy, sleep = { delay(it) }) {
                val fresh = AdbConnector.openOnce(context, tls, currentStore, CONNECT_TIMEOUT_MS)
                synchronized(this@SelfAdbLink) { liveConnection = fresh }
                fresh
            }
        }

    fun forget() {
        synchronized(this@SelfAdbLink) {
            liveConnection?.close()
            liveConnection = null
            pairedCache = false
            store?.clearAll()
        }
        _grantState.value = SelfAdbGrantState.UNKNOWN
        _state.value =
            if (PrivilegedShells.isSupported(Build.VERSION.SDK_INT)) {
                SelfAdbState.UNPAIRED
            } else {
                SelfAdbState.UNSUPPORTED
            }
    }
}
