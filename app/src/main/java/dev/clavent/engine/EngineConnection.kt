// Adapted from dsh-android: app/src/main/java/io/github/jackwener/dsh/core/engine/EngineManager.kt (bind, start,
// stale-process replacement, initialize).
// DSH_REF 283a6eafeba171f744951c0d4f3182e47f8f197f
// Licensed under the Apache License, Version 2.0 (http://www.apache.org/licenses/LICENSE-2.0).
package dev.clavent.engine

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.Process
import android.os.SystemClock
import dev.clavent.chat.QuestionCenter
import dev.clavent.diag.DiagLog
import dev.clavent.keepalive.TokenStore
import dev.clavent.mcp.PhoneMcpEndpoint
import dev.clavent.mcp.PhoneMcpRecovery
import dev.clavent.mcp.RemoteMcpStore
import dev.clavent.mcp.RemoteMcpTokens
import dev.clavent.policy.ApprovalAnswer
import dev.clavent.settings.AppSettings
import dev.clavent.settings.SecretStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Collections
import java.util.WeakHashMap

// DshRoute lives in :engine (G2/A1); same package, no import needed.

/**
 * The UI process's handle on [EngineService] (`:engine`). Binds it, receives the SDK pipe ends as
 * [ParcelFileDescriptor]s, builds a [DshClient] (subscribed through [EngineRelay] before `initialize`), and wires
 * [decide] (DshApprovals) as its approval hook. Stops the engine after [IDLE_MS] without a running chat turn.
 * A generation that launched without phone tools (F2 probe failed at its start, reported in the start
 * bundle) is instead stopped at the next idle point once the endpoint verifies, so the next start —
 * which re-probes — picks the phone tools up (see PhoneMcpRecovery).
 * P0-08: [crashGuard] refuses to restart an engine that keeps crashing; every crash is recorded in
 * [DiagLog] with a short reason (never secrets or content).
 */
class EngineConnection(
    private val context: Context,
    private val decide: suspend (ApprovalRequest) -> ApprovalAnswer,
    /** Some chat turn is running: the idle shutdown waits. */
    private val busy: () -> Boolean,
    private val route: () -> DshRoute = { DshRoute.DEFAULT },
    /** The chat's question cards: the agent's ask_user_question is answered there. */
    private val questions: QuestionCenter? = null,
    /**
     * Launch values built in this (main) process when the engine starts (P0-5): the `:engine`
     * process reads no SharedPreferences itself, so it receives these over the binder instead.
     */
    private val launchValues: () -> EngineLaunchValues = {
        val providers = engineProviders(context)
        val servers = RemoteMcpStore(context.filesDir).all()
        EngineLaunchValues(
            phoneMcpToken = TokenStore.get(context),
            personality = AppSettings(context).personality.value,
            providers = providers.engineProviders(),
            keys = providers.keys(),
            mcpTokens = RemoteMcpTokens(SecretStore(context)).forServers(servers),
            remoteMcpServers = servers,
        )
    },
) : DshEngine {
    private class Live(val client: DshClient, val conn: ServiceConnection, val pid: Int)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val relay = EngineRelay(scope)
    private val mutex = Mutex()

    @Volatile private var live: Live? = null

    /** The generation being started (bound, not yet initialized): a stop kills it too. */
    @Volatile private var starting: Live? = null

    /** Bumped by every [stop]: a start that began before it must not hand out its client. */
    @Volatile private var generation = 0L

    /** Generations ended by [stop]: their Closed is intentional, not a crash. */
    private val stoppedClients =
        Collections.synchronizedSet(
            Collections.newSetFromMap(WeakHashMap<DshClient, Boolean>()),
        )

    /** P0-08: the crash-loop guard; exposed so repair and the diagnostics UI can read/reset it. */
    val crashGuard = EngineCrashGuard()

    /** Full approval is on (wired by the app, which owns the mode): handed to every client so the
     *  engine's loop guard never asks there (dongu-korumasi slice 4). */
    @Volatile
    var fullApproval: () -> Boolean = { false }

    /** The user's parametric agent limits (Settings › Agent limits): handed to every client and
     *  re-sent with every prompt's permission call. */
    @Volatile
    var agentLimits: () -> AgentLimits = { AgentLimits() }

    /** Wires the app-owned modes: full approval (the loop guard never asks there) and the user's
     *  parametric agent limits, both re-sent with every prompt. */
    fun wireLimits(
        approveAll: () -> Boolean,
        limits: () -> AgentLimits,
    ) {
        fullApproval = approveAll
        agentLimits = limits
    }

    /** Generations whose crash was already recorded: one death arrives as a channel close and a failed start. */
    private val crashRecordedClients =
        Collections.synchronizedSet(
            Collections.newSetFromMap(WeakHashMap<DshClient, Boolean>()),
        )

    @Volatile private var stopping: Job? = null

    @Volatile private var idleSince = SystemClock.elapsedRealtime()

    /**
     * The live generation launched without phone tools (its F2 probe failed in EngineLaunch);
     * the idle loop re-checks the endpoint and restarts it once verified (see [PhoneMcpRecovery]).
     */
    @Volatile private var startedWithoutPhoneTools = false

    private val _alive = MutableStateFlow(false)
    override val alive: StateFlow<Boolean> = _alive
    override val updates: SharedFlow<EngineUpdate> = relay.updates
    override val current: DshClient? get() = live?.client?.takeIf { !it.isClosed }

    init {
        scope.launch {
            while (isActive) {
                // No timer while the engine is stopped. A new client wakes us via the state flow.
                _alive.first { it }
                delay(IDLE_CHECK_MS)
                val observed = live ?: continue
                val turnBusy = busy()
                val restartToolless =
                    PhoneMcpRecovery.shouldRestartAtIdle(
                        startedWithoutPhoneTools,
                        turnBusy,
                        ::phoneMcpEndpointVerified,
                    )
                // A probe may outlive its client. Recheck under the same lock as client().
                mutex.withLock {
                    if (live !== observed) return@withLock
                    val now = SystemClock.elapsedRealtime()
                    if (turnBusy || busy()) {
                        idleSince = now
                    } else if (restartToolless) {
                        DiagLog.log(TAG, "phone-mcp verified after toolless start: restarting engine at idle")
                        stop()
                    } else if (now - idleSince >= IDLE_MS) {
                        DiagLog.log(TAG, "dsh engine idle for ${IDLE_MS / 60_000} min: stopping")
                        stop()
                    }
                }
            }
        }
    }

    /** F2 recovery probe, in this (main) process: true only when the recorded port answers our token. */
    private fun phoneMcpEndpointVerified(): Boolean {
        val port = PhoneMcpEndpoint.readPort(File(context.filesDir, PhoneMcpEndpoint.FILE_NAME)) ?: return false
        return PhoneMcpEndpoint.probe(port, TokenStore.get(context))
    }

    override suspend fun client(): DshClient =
        // The start path blocks (launch values, binder start, initialize): UI probes call this on the
        // main thread, so it always runs on IO instead of the caller's thread.
        withContext(Dispatchers.IO) {
            mutex.withLock {
                idleSince = SystemClock.elapsedRealtime()
                stopping?.join()
                live?.takeIf { !it.client.isClosed }?.let { return@withLock it.client }
                if (!crashGuard.tryAcquireStart()) {
                    DiagLog.log(TAG, "dsh engine crash loop: start blocked")
                    throw EngineCrashLoopException()
                }
                start()
            }
        }

    override fun stop() {
        generation++
        startedWithoutPhoneTools = false
        // A cold start in progress: kill it now; its initialize fails and start() sees the new generation.
        starting?.let { s ->
            stoppedClients += s.client
            finish(s)
        }
        val l = live ?: return
        live = null
        _alive.value = false
        stoppedClients += l.client
        stopping =
            scope.launch {
                // dsh flushes its session logs on shutdown; a stuck engine is killed anyway.
                withTimeoutOrNull(SHUTDOWN_GRACE_MS) { runCatching { l.client.shutdown() } }
                finish(l)
            }
    }

    private fun finish(l: Live) {
        runCatching { Process.killProcess(l.pid) }
        l.client.close()
        runCatching { context.unbindService(l.conn) }
    }

    /**
     * Records one engine crash in [DiagLog] (short reason only, never secrets or conversation content) and
     * feeds the crash-loop guard. One generation is recorded once: its death arrives both as a channel
     * close and as a failed start. Intentional stops are skipped, here as well as by the callers.
     */
    private fun recordEngineCrash(
        reason: String,
        client: DshClient? = null,
    ) {
        if (client != null) {
            if (client in stoppedClients) return
            synchronized(crashRecordedClients) {
                if (!crashRecordedClients.add(client)) return
            }
        }
        crashGuard.recordCrash(reason)
        val recent = crashGuard.recentCrashes()
        DiagLog.log(TAG, "engine crash recorded: $reason (${recent.size}/${crashGuard.maxCrashes} in window)")
        if (recent.size == crashGuard.maxCrashes) {
            DiagLog.log(TAG, "engine crash loop: auto-restart blocked until repair, one-shot retry or window expiry")
        }
    }

    private fun crashReason(e: Throwable): String = "${e.javaClass.simpleName}: ${e.message.orEmpty().replace('\n', ' ')}".take(CRASH_REASON_MAX)

    private suspend fun start(): DshClient {
        val t0 = SystemClock.elapsedRealtime()
        val gen = generation
        var begun: DshClient? = null
        var startedLive: Live? = null
        try {
            var (service, conn) = bind()
            if (runCatching { service.isRunning }.getOrDefault(false)) {
                // An earlier UI process died while :engine lived on; Node starts once per process, so replace it.
                DiagLog.log(TAG, "dsh engine process already ran Node: replacing it")
                runCatching { Process.killProcess(service.pid()) }
                runCatching { context.unbindService(conn) }
                delay(STALE_KILL_WAIT_MS)
                val again = bind()
                service = again.first
                conn = again.second
            }
            val pid = service.pid()
            val bundle =
                try {
                    service.start(
                        Bundle().apply { putString(EngineService.KEY_LAUNCH_VALUES, launchValues().toJson()) },
                    )
                } catch (e: Exception) {
                    runCatching { context.unbindService(conn) }
                    throw e
                }
            bundle.classLoader = ParcelFileDescriptor::class.java.classLoader
            // Exact F2 outcome of this start (reported by EngineLaunch.prepare via EngineService):
            // no re-probe race, so a healthy generation is never restarted by mistake.
            startedWithoutPhoneTools = !bundle.getBoolean(EngineService.KEY_PHONE_TOOLS)
            val sdkIn = requireNotNull(pfd(bundle, EngineService.KEY_SDK_IN)) { "engine gave no stdin" }
            val sdkOut = requireNotNull(pfd(bundle, EngineService.KEY_SDK_OUT)) { "engine gave no stdout" }
            val peer =
                JsonRpcPeer(
                    ParcelFileDescriptor.AutoCloseInputStream(sdkOut),
                    ParcelFileDescriptor.AutoCloseOutputStream(sdkIn),
                    scope,
                )
            val client = DshClient(peer)
            begun = client
            client.approvals = decide
            questions?.let { q ->
                client.questions = q::ask
                client.questionCancelled = q::cancel
            }
            client.fullApproval = fullApproval
            client.agentLimits = agentLimits
            val l = Live(client, conn, pid)
            startedLive = l
            // Subscribed before initialize: the SDK flow has no replay.
            relay.attach(client, intentional = { client in stoppedClients }) {
                DiagLog.log(TAG, "dsh engine channel closed")
                recordEngineCrash("channel closed", client)
                if (live === l) {
                    live = null
                    startedWithoutPhoneTools = false
                    _alive.value = false
                }
                runCatching { context.unbindService(conn) }
            }
            starting = l
        } catch (e: TimeoutCancellationException) {
            recordEngineCrash(crashReason(e), begun)
            throw e
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A failed bind/start counts against the crash loop; a caller-cancelled start does not.
            recordEngineCrash(crashReason(e), begun)
            throw e
        }
        val client = requireNotNull(begun)
        val l = requireNotNull(startedLive)

        try {
            if (generation != gen) throw EngineStoppedException()
            val r = route()
            withTimeout(INIT_TIMEOUT_MS) { client.initialize(r.provider, r.model, r.effort, File(context.filesDir, "home").path) }
            DiagLog.log(TAG, "dsh engine ready in ${SystemClock.elapsedRealtime() - t0} ms (route ${r.provider}/${r.model})")
            if (generation != gen) throw EngineStoppedException()
        } catch (e: Exception) {
            // Aborted: a stop() came in (EngineStoppedException for every waiting caller), or the caller itself was
            // cancelled (its CancellationException goes on). Neither is a failure of the engine.
            val stoppedByStop = generation != gen || e is EngineStoppedException
            val aborted = stoppedByStop || (e is CancellationException && e !is TimeoutCancellationException)
            if (aborted) {
                stoppedClients += client
                DiagLog.log(TAG, "dsh engine start aborted")
            } else {
                DiagLog.error(TAG, "dsh engine initialize failed", e)
                recordEngineCrash(crashReason(e), client)
            }
            finish(l)
            if (stoppedByStop) throw (e as? EngineStoppedException ?: EngineStoppedException())
            if (aborted) throw e
            // A timeout is a failure the chat shows, not a cancellation of the caller.
            if (e is TimeoutCancellationException) throw IllegalStateException("engine initialize timed out", e)
            throw e
        } finally {
            starting = null
        }
        live = l
        _alive.value = true
        crashGuard.recordSuccess()
        return client
    }

    @Suppress("DEPRECATION")
    private fun pfd(
        bundle: Bundle,
        key: String,
    ): ParcelFileDescriptor? = bundle.getParcelable(key)

    private suspend fun bind(): Pair<IEngineService, ServiceConnection> {
        val intent = Intent(context, EngineService::class.java)
        context.startForegroundService(intent)
        val ready = CompletableDeferred<IEngineService>()
        val conn =
            object : ServiceConnection {
                override fun onServiceConnected(
                    name: ComponentName?,
                    binder: IBinder?,
                ) {
                    ready.complete(IEngineService.Stub.asInterface(binder))
                }

                override fun onServiceDisconnected(name: ComponentName?) {
                    // The :engine process died; its pipes reach EOF, which ends the client (relay Closed).
                    ready.completeExceptionally(IllegalStateException("engine service disconnected"))
                }
            }
        check(context.bindService(intent, conn, Context.BIND_AUTO_CREATE or Context.BIND_IMPORTANT)) { "cannot bind the engine service" }
        return try {
            withTimeout(BIND_TIMEOUT_MS) { ready.await() } to conn
        } catch (e: Exception) {
            runCatching { context.unbindService(conn) }
            throw e
        }
    }

    private companion object {
        const val TAG = "engine"
        const val IDLE_MS = 5 * 60_000L
        const val IDLE_CHECK_MS = 30_000L
        const val SHUTDOWN_GRACE_MS = 1_500L
        const val STALE_KILL_WAIT_MS = 500L
        const val BIND_TIMEOUT_MS = 15_000L
        const val INIT_TIMEOUT_MS = 90_000L
        const val CRASH_REASON_MAX = 160
    }
}

/**
 * The main-process EngineProviders seam (G2/A1): adapts the app's DshProviders (:settings) for
 * launches. Main process only — it reads that process's preferences; the `:engine` process
 * receives the resulting values over the binder (P0-5).
 */
internal fun engineProviders(
    context: Context,
    providers: dev.clavent.settings.DshProviders = dev.clavent.settings.DshProviders(context),
): EngineProviders {
    return object : EngineProviders {
        override fun engineProviders() = providers.engineProviders()

        override fun keys() = providers.keys()
    }
}
