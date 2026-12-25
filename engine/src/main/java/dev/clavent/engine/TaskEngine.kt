package dev.clavent.engine

import android.os.Process
import dev.clavent.automation.LegacyKill
import dev.clavent.automation.RunResult
import dev.clavent.automation.SameUidTracker
import dev.clavent.chat.DshEventMapper
import dev.clavent.chat.StreamEvent
import dev.clavent.chat.processMapStrict
import dev.clavent.mcp.ToolEvidence
import dev.clavent.mcp.TurnResources
import dev.clavent.policy.ApprovalAnswer
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.screen.ScreenDecider
import dev.clavent.trace.TraceRecorder
import dev.clavent.trace.TraceStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * One automation task on dsh, in its own OS process: `libdshnode.so` (a PIE `node` executable shipped in
 * nativeLibraryDir) started by [Launcher] as a child of the app's main process, never the `:engine` process the chat
 * uses — so EngineConnection.stop() (which kills the `:engine` pid) cannot reach it, and ending a task cannot reach a
 * chat (dsh has no per-session cancel: stopping a run means stopping its engine).
 *
 * The run: session `auto_<taskId>_<uuid>`, `initialize` → `session/prompt` (workspace-write preset, DshClient) →
 * the root session's `turn/end` → `shutdown`. Its approval cards go to [approvalsFor] (the task's allow-list, never
 * the user); its phone-mcp calls carry a per-run token registered with [taskCalls]. The result text is the last
 * assistant message of the root session. A timeout SIGKILLs the whole process tree, deepest first.
 */
class TaskEngine(
    private val launcher: Launcher,
    private val approvalsFor: (allowed: Set<String>) -> (suspend (ApprovalRequest) -> ApprovalAnswer),
    private val taskCalls: TaskCalls,
    /** The task's working directory (`<filesDir>/home`). */
    private val cwd: String,
    private val texts: Texts,
    private val route: () -> DshRoute = { DshRoute.DEFAULT },
    /** Optional task-specific route (e.g. a cheaper model for simple background jobs). */
    private val taskRoute: ((String) -> DshRoute)? = null,
    /** Raw engine events for durable task history; never log secrets here. */
    private val onEvent: (String, JsonObject) -> Unit = { _, _ -> },
    /** The same events as the chat reads them. The mapper adds up a turn's tokens, so each event goes through it once, here. */
    private val onStream: (String, List<StreamEvent>) -> Unit = { _, _ -> },
    private val trace: TraceRecorder? = null,
    /** What the user calls a task, by its id; its record carries this name. */
    private val nameOf: (String) -> String = { it },
    /** Same-uid descendants of a pid (production: strict /proc walk, `descendantsOfStrict`). */
    private val descendants: (Long) -> List<Long> = { dev.clavent.chat.descendantsOfStrict(it).getOrThrow() },
    /** All visible same-uid pid -> parent links; task lifetime tracking diffs these against a pre-run baseline. */
    private val processSnapshot: () -> Result<Map<Long, Long>> = { processMapStrict() },
    /** SIGKILL one pid. */
    private val signal: (Long) -> Unit = { Process.sendSignal(it.toInt(), SIGKILL) },
    /** Whether a pid still exists. */
    private val alive: (Long) -> Boolean = { File("/proc/$it").exists() },
    /** App-lifetime scope for a task window that must outlive this run while an orphaned child is still alive. */
    private val windowScope: CoroutineScope,
    /** Diagnostics only: never prompt or result text. */
    private val log: (String) -> Unit = {},
    /** The decision model (ADR-0037): screen tools filter by the task's request. */
    private val decisions: ScreenDecider? = null,
) : DshTaskEngine {
    /** The started engine process. */
    interface TaskProcess {
        /** OS pid, or 0 when unknown (then only the process itself is killed). */
        val pid: Long
        val stdin: OutputStream
        val stdout: InputStream

        fun isAlive(): Boolean

        /** Waits up to [ms] for the process to exit; true when it has. */
        fun waitFor(ms: Long): Boolean

        fun destroyForcibly()
    }

    /** Installs/prepares the engine and starts one process whose phone-mcp bearer is [phoneMcpToken]. */
    fun interface Launcher {
        fun start(phoneMcpToken: String): TaskProcess
    }

    /** User-visible result texts (strings.xml in production). */
    interface Texts {
        fun timedOut(seconds: Long): String

        fun engineClosed(): String

        fun noAnswer(): String

        /** [unconfirmed]: what the agent itself said it could not confirm. */
        fun needsCheck(unconfirmed: String? = null): String

        fun notificationFailed(): String
    }

    private class Outcome(
        val ok: Boolean,
        val error: String?,
        val closed: Boolean = false,
        val warning: String? = null,
    )

    /** Runs under way; [stopAll] ends each like a failed turn, so the normal shutdown and tree kill follow. */
    private val running = ConcurrentHashMap<CompletableDeferred<Outcome>, String>()

    /** The user's Stop (D.14): every running task ends now with [reason] as its result. */
    fun stopAll(reason: String) {
        running.keys.forEach { it.complete(Outcome(false, reason)) }
    }

    /** Ends the run of one task and leaves the others alone. */
    fun stop(
        taskId: String,
        reason: String,
    ) = running.filterValues { it == taskId }.keys.forEach { it.complete(Outcome(false, reason)) }

    /** Every PID snapshot seen during a run, used to kill the tree while its root is still addressable. */
    private class TreeTracker(private val descendants: (Long) -> List<Long>) {
        val pids = linkedSetOf<Long>()

        fun snapshot(pid: Long): List<Long> {
            if (pid <= 0) return emptyList()
            return runCatching { descendants(pid) }.getOrDefault(emptyList()).also { pids += it }
        }
    }

    override suspend fun run(
        taskId: String,
        prompt: String,
        allowedTools: Set<String>,
        timeoutMs: Long,
        taskModel: String,
        routeOverride: DshRoute?,
        onProcessStarted: (Long, String) -> Unit,
    ): RunResult =
        withContext(Dispatchers.IO) {
            // `/` separates subagent sessions; keep the task id a single segment.
            val sessionId = "auto_${taskId.replace(UNSAFE_ID, "-")}_${UUID.randomUUID()}"
            val tracker = SameUidTracker(processSnapshot)
            val traceId = trace?.start("dsh", nameOf(taskId))
            val traceToolStarts = HashMap<String, Long>()
            var traceFinished = false
            taskCalls.enterTask()
            val token = taskCalls.register(TaskCalls.Grant(taskId, allowedTools))
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            var proc: TaskProcess? = null
            var outcomeRef: CompletableDeferred<Outcome>? = null
            val tree = TreeTracker(descendants)
            try {
                val p = launcher.start(token).also { proc = it }
                onProcessStarted(p.pid, sessionId)
                traceId?.let { trace?.step(it, TraceStep(System.currentTimeMillis(), "engine", "dsh", sessionId)) }
                tracker.note(p.pid)
                if (p.pid <= 0) log("task engine pid unknown: a timeout can only kill the engine process itself")
                val client = DshClient(JsonRpcPeer(p.stdout, p.stdin, scope)).also { it.agentLimits = { taskLimits(taskId, agentLimits()) } }
                val approve = approvalsFor(allowedTools)
                val blocked = AtomicBoolean()
                val notified = AtomicBoolean()
                client.approvals = { request ->
                    // The automatic allow-list never displays a card. Surface an unmet request only.
                    approve(request).also { if (!it.allowed) blocked.set(true) }
                }
                val lastText = AtomicReference<String?>(null)
                val outcome =
                    CompletableDeferred<Outcome>().also {
                        running[it] = taskId
                        outcomeRef = it
                    }
                // Subscribed before the first request (UNDISPATCHED reaches the collector at once): no replay.
                scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    // These belong to one ordered event stream. A call alone proves no side effect.
                    val pendingTools = mutableMapOf<String, String>()
                    val evidence = ToolEvidence()
                    var notificationFailed = false
                    client.updates.collect { u ->
                        when (u) {
                            is DshUpdate.Event ->
                                if (u.sessionId == sessionId) {
                                    onEvent(u.sessionId, u.event)
                                    val events = DshEventMapper.map(u.sessionId, u.event)
                                    onStream(u.sessionId, events)
                                    events.forEach { e ->
                                        when (e) {
                                            is StreamEvent.Text -> lastText.set(e.text)
                                            is StreamEvent.ToolUse -> {
                                                pendingTools[e.id] = e.name
                                                traceToolStarts[e.id] = System.currentTimeMillis()
                                                traceId?.let {
                                                    trace?.step(
                                                        it,
                                                        TraceStep(System.currentTimeMillis(), "tool_start", e.name, e.summary),
                                                    )
                                                }
                                            }
                                            is StreamEvent.ToolResult -> {
                                                val name = pendingTools.remove(e.toolUseId).orEmpty()
                                                if (name.substringAfterLast("__") == "notify_user") {
                                                    if (!e.isError && e.text.trimEnd().substringAfterLast('\n') == "effect: CHANGED") {
                                                        notified.set(true)
                                                    } else {
                                                        notificationFailed = true
                                                    }
                                                } else {
                                                    evidence.record(name, e.text, e.isError)
                                                }
                                                val start = traceToolStarts.remove(e.toolUseId)
                                                traceId?.let {
                                                    trace?.step(
                                                        it,
                                                        TraceStep(
                                                            System.currentTimeMillis(),
                                                            "tool_result",
                                                            null,
                                                            e.text,
                                                            start?.let { s -> System.currentTimeMillis() - s },
                                                            e.isError,
                                                        ),
                                                    )
                                                }
                                            }
                                            is StreamEvent.Done -> {
                                                val warning =
                                                    when {
                                                        evidence.needsCheck -> texts.needsCheck(evidence.selfCheck?.unconfirmed)
                                                        (notificationFailed || pendingTools.values.any { it.substringAfterLast("__") == "notify_user" }) && !notified.get() ->
                                                            texts.notificationFailed()
                                                        pendingTools.isNotEmpty() -> texts.needsCheck()
                                                        else -> null
                                                    }
                                                val ok = !e.isError && warning == null
                                                traceFinished = true
                                                traceId?.let { trace?.finish(it, e.tokens, e.costUsd, !ok) }
                                                outcome.complete(Outcome(ok, e.text, warning = warning))
                                            }
                                            else -> Unit
                                        }
                                    }
                                }
                            DshUpdate.Closed -> outcome.complete(Outcome(false, null, closed = true))
                        }
                    }
                }
                val done =
                    withTimeoutOrNull(timeoutMs) {
                        val r = routeOverride ?: taskRoute?.invoke(taskModel) ?: route()
                        client.initialize(r.provider, r.model, r.effort, cwd)
                        decisions?.request = prompt
                        client.prompt(sessionId, prompt, emptyList(), steer = false, mode = TaskTools.mode(allowedTools))
                        outcome.await()
                    }
                if (done == null) {
                    log("task run timed out after ${timeoutMs / 1000}s: killing its engine")
                    killTree(p, tree, tracker)
                    val text = listOfNotNull(lastText.get(), texts.timedOut(timeoutMs / 1000)).joinToString("\n")
                    return@withContext RunResult(false, text, sessionId)
                }
                tree.snapshot(p.pid).also { tracker.note(*it.toLongArray()) }
                if (!done.closed) {
                    // dsh flushes its session log on shutdown; a stuck engine is killed in finally.
                    withTimeoutOrNull(SHUTDOWN_GRACE_MS) { runCatching { client.shutdown() } }
                }
                val last = lastText.get()
                val text =
                    when {
                        done.warning != null -> done.warning
                        done.ok -> last ?: texts.noAnswer()
                        done.closed -> listOfNotNull(last, texts.engineClosed()).joinToString("\n")
                        else -> listOfNotNull(last, done.error).joinToString("\n").ifEmpty { texts.noAnswer() }
                    }
                RunResult(done.ok, text, sessionId, notifyCalled = notified.get(), approvalRequested = blocked.get())
            } catch (e: CancellationException) {
                proc?.let { killTree(it, tree, tracker) }
                throw e
            } catch (e: Exception) {
                log("task run failed: ${e.javaClass.simpleName}")
                RunResult(false, e.message ?: texts.engineClosed(), sessionId)
            } finally {
                outcomeRef?.let { running.remove(it) }
                proc?.let { p ->
                    // Union every snapshot before waiting: once the engine exits its children may be reparented and
                    // no longer reachable through /proc. The normal path already took a snapshot before shutdown.
                    tree.snapshot(p.pid).also { tracker.note(*it.toLongArray()) }
                    if (!p.waitFor(EXIT_WAIT_MS)) {
                        killTree(p, tree, tracker)
                    } else {
                        val live = tree.pids.filter { pid -> runCatching { alive(pid) }.getOrDefault(true) }.asReversed()
                        if (live.isNotEmpty()) LegacyKill.killAndConfirm(live, signal, alive, KILL_CONFIRM_MS)
                    }
                }
                scope.cancel()
                // The run is over: revoke its bearer immediately. The full-mode window remains off until every
                // candidate same-uid process is gone; the dynamic tracker also sees reparented orphans and late forks.
                taskCalls.unregister(token).also { TurnResources.shared.releaseTurn(taskId) }
                taskCalls.exitTaskWhenGone(tracker::candidates, windowScope, log = log)
                if (!traceFinished) traceId?.let { trace?.finish(it, isError = true) }
            }
        }

    /** SIGKILL the engine's descendants (deepest first), then the engine; returns any pid still alive afterwards. */
    private fun killTree(
        p: TaskProcess,
        tree: TreeTracker,
        tracker: SameUidTracker,
    ): List<Long> {
        if (p.pid > 0) {
            val targets = tree.snapshot(p.pid).asReversed() + p.pid
            tree.pids += p.pid
            tracker.note(p.pid)
            tracker.note(*tree.pids.toLongArray())
            val left = LegacyKill.killAndConfirm(targets, signal, alive, KILL_CONFIRM_MS)
            runCatching { p.destroyForcibly() }
            return left
        }
        runCatching { p.destroyForcibly() }
        return emptyList()
    }

    /** The user's parametric agent limits (Settings › Agent limits), sent with the run's prompt. */
    @Volatile
    var agentLimits: () -> AgentLimits = { AgentLimits() }

    /** A tighter limit for one kind of task; by default every task gets the user's own. */
    @Volatile
    var taskLimits: (String, AgentLimits) -> AgentLimits = { _, limits -> limits }

    private companion object {
        const val SIGKILL = 9
        const val SHUTDOWN_GRACE_MS = 1_500L
        const val EXIT_WAIT_MS = 1_500L
        const val KILL_CONFIRM_MS = 2_000L
        val UNSAFE_ID = Regex("[^A-Za-z0-9-]")
    }
}
