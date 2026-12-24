package dev.clavent.automation

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import android.os.Process
import androidx.core.app.NotificationCompat
import dev.clavent.automation.R
import dev.clavent.chat.Step
import dev.clavent.chat.StepState
import dev.clavent.chat.descendantsOfStrict
import dev.clavent.diag.DiagLog
import dev.clavent.mcp.untrusted
import dev.clavent.tools.notify.NotificationEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDateTime
import java.util.UUID

/**
 * Whether a queued request carries everything it needs in its snapshot (G1/D2): batch items
 * (`enqueueBatch`) and template steps have no task-store entry by design, so a missing task
 * must not fail them — plain task runs still require their task to exist.
 * Public since the :automation extraction (G2/A1): TaskRunnerGateTest in :app exercises it.
 */
fun mayRunFromSnapshot(request: TaskRunRequest): Boolean = request.templateSnapshot != null || request.batchId != null

/**
 * A run that finished well but whose condition did not hold ([AgentTask.conditionUnmet]) stays silent:
 * no notification and no feed card, so the sentinel line itself never reaches the user.
 */
fun conditionUnmetDeliverySuppressed(
    ok: Boolean,
    text: String,
): Boolean = ok && AgentTask.conditionUnmet(text)

/** The one tool every queued background run may always use: it only shows the owner a notification of this app. */
const val NOTIFY_USER_TOOL = "notify_user"

/**
 * A queued run's effective tool set: its snapshot allow-list plus [NOTIFY_USER_TOOL]. The snapshot itself
 * is unchanged, and the addition still answers to policy like every tool; no other tool is ever added.
 */
/** An unanswered or unmet prerequisite must not trigger a dependent action. */
internal fun canAdvanceChain(ok: Boolean, result: String): Boolean =
    ok && result.isNotBlank() && !AgentTask.conditionUnmet(result)

fun taskRunTools(allowed: Collection<String>): Set<String> = allowed.toSet() + NOTIFY_USER_TOOL

/** The last attempt's task list for a retry: a new engine session has not seen it (ADR-0081). */
private fun previousSteps(steps: List<Step>): String {
    if (steps.isEmpty()) return ""
    val lines =
        steps.take(MAX_RETRY_STEPS).mapIndexed { i, step ->
            val state =
                when (step.state) {
                    StepState.DONE -> "tamam"
                    StepState.ACTIVE -> "yarım"
                    StepState.PENDING -> "bekliyor"
                }
            "${i + 1}. [$state] ${step.text.replace('\n', ' ').take(MAX_RETRY_STEP_CHARS)}"
        }
    val more = if (steps.size > MAX_RETRY_STEPS) "\n(${steps.size - MAX_RETRY_STEPS} adım daha)" else ""
    // The list is the last attempt's own words, but those may quote a page or a message it was reading.
    return "\n[Önceki denemenin yapılacaklar listesi:\n" +
        untrusted("previous-attempt", lines.joinToString("\n") + more) +
        "\nTamam olanları yineleme. Yarım kalan adım kısmen gerçekleşmiş olabilir, önce durumunu kontrol et." +
        " Listeyi todo_write ile yeniden yaz ve açık adımlardan devam et.]"
}

private const val MAX_RETRY_STEPS = 40
private const val MAX_RETRY_STEP_CHARS = 200

/**
 * The prompt a queued run gets: its own prompt plus one line naming [NOTIFY_USER_TOOL]. A [retry] is also told
 * what the last attempt's list said ([previous]).
 */
fun taskRunPrompt(
    prompt: String,
    retry: Boolean = false,
    previous: List<Step> = emptyList(),
): String =
    prompt +
        "\n\n[Çok adımlı işte bağımlılıkları sırala. Her adımın sonucunu doğrula. Bir adım başarısızsa ona bağlı işlemleri durdur.]" +
        (if (retry) "\n[Bu bir yeniden deneme. Önce mevcut durumu oku. Tamamlanan adımları atla. Sonucu belirsiz yazma, gönderme veya ödeme işlemini yineleme. Doğrulayamıyorsan dur ve bildir.]" else "") +
        (if (retry) previousSteps(previous) else "") +
        "\n\n[notify_user her zaman kullanılabilir;" +
        " sonuç kullanıcının dikkatini gerektiriyorsa bildirimi onunla gönder.]"

/**
 * Runs automation tasks one at a time, separate from the chat session, and posts the result as a notification.
 * Started by KeepAliveService so it keeps going with the screen off. Every run goes through the embedded dsh
 * engine ([taskEngine]: the task's allow-list plus `notify_user`, never the user, never full approval mode).
 */
class TaskRunner(
    private val context: Context,
    // G2/A1 seam: DshTaskEngine is this module's interface (the app adapts its TaskEngine);
    // notifications are injected because :tools stays out of :automation.
    val store: TaskStore,
    private val history: dev.clavent.chat.ChatHistory,
    /** M-6: the multi-step templates. Default keeps existing call sites unchanged (only the App constructs a runner). */
    val templates: TemplateStore = TemplateStore(context.filesDir),
    /** Runs every task on the embedded dsh engine; null fails a run closed instead of starting a legacy process. */
    private val taskEngine: dev.clavent.engine.DshTaskEngine? = null,
    private val dshRoute: () -> dev.clavent.engine.DshRoute = { dev.clavent.engine.DshRoute.DEFAULT },
    /** Durable FIFO and run ledger; queued authority is snapshotted before any engine starts. */
    val queue: TaskQueue = TaskQueue(context.filesDir),
    /** Why a dsh task must not start on this route (no key, signed out), or null (OpenCode audit P0.5). */
    private val credentialCheck: suspend (dev.clavent.engine.DshRoute) -> Int? = { null },
    /** E4: whether the main chat has a turn running (idle-only tasks wait for it). */
    private val chatBusy: () -> Boolean = { false },
    /** D.14: the user's Pause; a queued run starts only while it is open. */
    private val pauseGate: dev.clavent.mcp.PauseGate = dev.clavent.mcp.PauseGate.shared,
    /** Tasarım 5 · Ayarlar "Duraklat": a due run stays QUEUED until Sürdür. */
    private val hold: BackgroundHold? = null,
    /** Notification arrivals that can trigger tasks; empty in tests. */
    private val notifications: kotlinx.coroutines.flow.Flow<NotificationEntry> = kotlinx.coroutines.flow.emptyFlow(),
    /** Exact-alarm broadcast intent for a task id (the app's AlarmReceiver, G2/A1 seam). */
    private val alarmIntent: (Context, String) -> Intent,
    /** Main-screen intent for notification taps (the app's MainActivity, G2/A1 seam). */
    private val openIntent: (Context) -> Intent,
    /** Whether quiet hours currently silence result notifications; the app supplies its settings prefs. */
    private val quietHours: () -> Boolean = { false },
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mutex = Mutex()
    private var started = false

    /**
     * Deterministic connectors (ADR-0004, G3/U6), wired by the keep-alive service once the MCP
     * handler exists: notification arrivals and the 30-second tick also drive them.
     */
    var connectors: ConnectorEngine? = null

    /**
     * Starts the host wiring that builds [connectors] (the app sets this to start
     * KeepAliveService, whose engine goes through the same PolicyEngine handler).
     * Invoked by [connectorWiring] on start or an unwired trigger — e.g. a process woken by AlarmReceiver.
     */
    var ensureConnectors: () -> Unit = {}

    // Asks ensureConnectors once per unwired episode; logs a dropped trigger once (no notification content).
    private val connectorWiring = ConnectorWiringGate({ ensureConnectors() }) { DiagLog.log(TAG, it) }

    private val _tasks = MutableStateFlow(store.all())
    val tasks: StateFlow<List<AgentTask>> = _tasks
    private val _running = MutableStateFlow<String?>(null)
    val running: StateFlow<String?> = _running
    private val _queueError = MutableStateFlow<Int?>(null)
    val queueError: StateFlow<Int?> = _queueError
    val runHistory: StateFlow<List<QueuedTaskRun>> get() = queue.runs // lazy: loads on first access

    /** One-time corruption notices for tasks/templates (report §4.8); the automation screen shows them. */
    val taskStoreNotice: StateFlow<CorruptStoreNotice?> = store.corruption
    val templateStoreNotice: StateFlow<CorruptStoreNotice?> = templates.corruption

    fun acknowledgeStoreNotices() {
        store.acknowledgeCorruption()
        templates.acknowledgeCorruption()
    }

    private fun queueFailure(e: Throwable) {
        _queueError.value = recordQueueFailure(e)
        DiagLog.error(TAG, "queue", e)
    }

    fun refresh() {
        _tasks.value = store.all()
    }

    fun upsert(t: AgentTask) {
        store.upsert(resumedIfReenabled(t))
        refresh()
    }

    fun delete(id: String) {
        queue.cancelTask(id)
        store.delete(id)
        refresh()
    }

    fun cancelRun(id: String): Boolean = queue.cancel(id)

    /** Takes every waiting run off the queue (the user's full stop); how many. The tasks keep their schedules. */
    fun cancelQueued(): Int = queue.pending().count { queue.cancel(it.id) }

    fun retryRun(id: String): QueuedTaskRun? = if (queue.runs.value.any { it.id == id && it.request.quiet }) null else queue.retry(id)

    /** Why no task can reach its model now (no key, signed out, the day's limit), as a text id; null when one can. */
    suspend fun blocked(): Int? = credentialCheck(dshRoute())

    /** One work turn of a goal; [key] finds it again in [runHistory]. Null when the queue would not take it. */
    fun enqueueGoal(
        id: String,
        name: String,
        prompt: String,
        allowedTools: Set<String>,
        key: String,
    ): QueuedTaskRun? {
        val route = dshRoute()
        return try {
            queue.enqueue(
                TaskRunRequest(
                    id = id,
                    name = name,
                    prompt = prompt.take(TaskQueue.MAX_PROMPT),
                    model = "",
                    routeProvider = route.provider,
                    routeModel = route.model,
                    routeEffort = route.effort,
                    allowedTools = allowedTools.toList(),
                    triggerKey = key,
                    batchId = id,
                    quiet = true,
                ),
            )
        } catch (e: Exception) {
            queueFailure(e)
            null
        }
    }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        // KeepAliveService wires this before start(); an unwired host asks instead of dropping triggers.
        connectorWiring.ensure(connectors)
        scope.launch {
            // A process that died mid-run cannot know whether its side effects completed: fail it, never auto-repeat it.
            runCatching { recoverInterruptedRuns() }.onFailure { DiagLog.error(TAG, "queue recovery", it) }
            while (isActive) {
                val next = queue.pending().firstOrNull()
                if (next == null) {
                    // Idle-quiet: suspend on the queue flow until work is enqueued (was a 250 ms poll).
                    queue.runs.first { runs -> runs.any { it.state == TaskRunState.QUEUED } }
                } else {
                    try {
                        execute(next)
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        DiagLog.error(TAG, "queued task", e)
                        queue.finish(next.id, false, e.message ?: "task failed")
                        _running.value = null
                        refresh()
                    }
                    // Sequential pacing for multi-item work; no parallel burst at a site or app.
                    if (next.request.batchId != null) delay(BATCH_PACE_MS)
                }
            }
        }
        scope.launch {
            while (isActive) {
                // Idle-quiet (perf/keepalive-idle): with no timed task or scheduled connector enabled, sleep
                // until the task list changes instead of waking every 30 seconds. The 5-minute cap bounds how
                // long a connector edited on disk (no flow) can go unnoticed; daily/once triggers fire late
                // that day rather than being missed (see ConnectorEngine.onTick / Trigger.isDue).
                if (!Schedule.hasScheduledWork(_tasks.value) && connectors?.hasScheduled() != true) {
                    val seen = _tasks.value
                    withTimeoutOrNull(SCHED_IDLE_RECHECK_MS) { _tasks.first { it != seen } }
                    continue
                }
                schedulerTick(LocalDateTime.now())
                delay(SCHED_TICK_MS)
            }
        }
        scope.launch {
            notifications.collect { n ->
                runCatching { connectorWiring.trigger(connectors, "notification")?.onNotification(n) }
                    .onFailure { DiagLog.error(TAG, "connector notification", it) }
                store.all().filter { it.enabled && it.trigger.type == "notification" && matches(it.trigger, n) }.forEach { run(it.id, n) }
                onDeviceEvent(n.toDeviceEvent())
            }
        }
        scope.launch { deviceEvents.collect { onDeviceEvent(it) } }
    }

    private fun recoverInterruptedRuns() {
        queue.interrupted().forEach { run ->
            run.processes.asReversed().filter(TaskProcessIdentity::matches).forEach { identity ->
                val descendants = runCatching { descendantsOfStrict(identity.pid).getOrThrow() }.getOrDefault(emptyList())
                LegacyKill.killAndConfirm(
                    descendants.asReversed() + identity.pid,
                    { pid -> Process.sendSignal(pid.toInt(), SIGKILL) },
                    LegacyKill::alive,
                    KILL_CONFIRM_MS,
                )
            }
        }
        queue.recoverInterrupted()
    }

    private fun matches(
        t: Trigger,
        n: NotificationEntry,
    ): Boolean {
        val contains = t.contains
        return (t.packageName.isNullOrBlank() || n.packageName == t.packageName) &&
            (contains.isNullOrBlank() || "${n.title} ${n.text}".contains(contains, ignoreCase = true))
    }

    fun run(
        id: String,
        notification: NotificationEntry? = null,
        fromLoop: Boolean = false,
        /** E2: origin chat. B6: [event] is the starting edge (automatic: budget-gated like a notification). */
        origin: String? = null,
        event: DeviceEvent? = null,
    ) = scope.launch {
        val task = store.all().firstOrNull { it.id == id } ?: return@launch
        if (!mayAutoRun(task, notification != null, fromLoop, event != null)) return@launch
        val triggerKey =
            when {
                notification != null -> "notification:${notification.key}:${notification.postTime}"
                event != null -> EventMatcher.triggerKey(task.trigger, event)
                fromLoop -> "due:${task.id}:${task.lastRunAt}"
                else -> null
            }
        val route = dshRoute()
        _queueError.value = null
        runCatching {
            queue.enqueue(
                TaskRunRequest(
                    id = task.id,
                    name = task.name,
                    prompt = buildPrompt(task, notification, event),
                    model = "",
                    routeProvider = route.provider,
                    routeModel = route.model,
                    routeEffort = route.effort,
                    allowedTools = task.allowedTools,
                    remindOnly = task.remindOnly,
                    triggerKey = triggerKey,
                    originSession = origin,
                ),
            )
        }.onSuccess { recordRunStart(task) }.onFailure { queueFailure(it) }
    }

    /** Executes one durable snapshot. Only a QUEUED -> RUNNING transition may start engine work. */
    private suspend fun execute(queued: QueuedTaskRun) =
        mutex.withLock {
            hold?.awaitOpen()
            // D.14: a run due while paused waits here, still QUEUED, so its timeout starts only after Resume; Stop cancels it.
            if (!startWhenOpen(pauseGate) { runQueued(queued) }) queue.cancel(queued.id)
        }

    private suspend fun runQueued(queued: QueuedTaskRun) {
        val run = queue.markRunning(queued.id) ?: return
        val task = store.all().firstOrNull { it.id == run.taskId }
        // Batch/template runs use their snapshot; a plain run with a deleted task fails here (G1/D2).
        if (task == null && !mayRunFromSnapshot(run.request)) {
            finishRun(run, RunResult(false, "task no longer exists", null), false)
            return
        }
        _running.value = run.request.chainId ?: run.taskId
        if (task != null) {
            store.update(
                run.taskId,
            ) { it.copy(lastRunAt = System.currentTimeMillis(), enabled = it.enabled && it.trigger.type != "once") }
        }
        if (run.request.remindOnly && task != null) {
            runCatching { remind(task) }.onFailure { DiagLog.error(TAG, "remind", it) }
            finishRun(run, RunResult(true, "reminder posted", null), false)
            _running.value = null
            refresh()
            return
        }
        withShortWakeLock({ taskWakeLock() }) {
            try {
                DiagLog.log(TAG, "Task '${run.request.name}' started")
                val blocked =
                    run.request.routeProvider?.let { provider ->
                        runCatching {
                            credentialCheck(
                                dev.clavent.engine.DshRoute(
                                    provider,
                                    run.request.routeModel.orEmpty(),
                                    run.request.routeEffort,
                                ),
                            )
                        }.getOrNull()
                    }
                val outcome =
                    if (blocked != null) {
                        RunResult(false, context.getString(blocked), null)
                    } else {
                        invoke(
                            if (run.request.quiet) {
                                run.request.prompt
                            } else {
                                taskRunPrompt(
                                    withRecall(run.request.prompt),
                                    retry = run.retryOf != null,
                                    previous = stepsBefore(run),
                                )
                            },
                            run.request.model,
                            taskId = run.request.chainId ?: run.request.id,
                            allowedTools = if (run.request.quiet) run.request.allowedTools.toSet() else taskRunTools(run.request.allowedTools),
                            routeOverride =
                                run.request.routeProvider?.let { provider ->
                                    dev.clavent.engine.DshRoute(
                                        provider,
                                        run.request.routeModel.orEmpty(),
                                        run.request.routeEffort,
                                    )
                                },
                            onProcess = { pid, session ->
                                queue.attachSession(run.id, session)
                                TaskProcessIdentity.capture(pid)?.let { queue.attachProcess(run.id, it) }
                            },
                        )
                    }
                val (ok, result, session) = outcome
                nameSession(session, run.request.name)
                if (session != null) runCatching { history.markTask(session, run.taskId) }
                if (task != null) store.update(run.taskId) { it.copy(lastResult = result.take(4000), lastOk = ok) }
                advanceChain(run, ok, result)
                finishRun(run, outcome, AgentTask.conditionUnmet(result))
                deliver(run, task, outcome)
                DiagLog.log(TAG, "Task '${run.request.name}' ${if (ok) "ok" else "failed"}")
            } catch (e: kotlinx.coroutines.CancellationException) {
                // Report B: a stop (or a dying engine peer) is not a failure. End the run CANCELLED and cancel
                // the rest of its chain. Rethrow ONLY when this coroutine itself was cancelled: an engine-side
                // CancellationException (e.g. JsonRpcPeer failing its handlers) must not kill the runner loop,
                // or every later scheduled/notification/connector task would enqueue but never run.
                queue.cancelRunning(run.id)
                if (!kotlinx.coroutines.currentCoroutineContext().isActive) throw e
            } catch (e: Exception) {
                DiagLog.error(TAG, "Task '${run.request.name}'", e)
                if (task != null) store.update(run.taskId) { it.copy(lastResult = e.message, lastOk = false) }
                finishRun(run, RunResult(false, e.message ?: "task failed", null), false)
                run.request.chainId?.let { queue.cancelChain(it) }
                deliver(run, task, RunResult(false, e.message.orEmpty(), null))
            } finally {
                _running.value = null
                refresh()
            }
        }
    }

    /** The task list of the newest earlier attempt of [run] that wrote one. */
    private fun stepsBefore(run: QueuedTaskRun): List<Step> {
        val runs = queue.runs.value.associateBy { it.id }
        return generateSequence(run.retryOf?.let(runs::get)) { it.retryOf?.let(runs::get) }
            .mapNotNull { it.sessionId }
            .map { session -> runCatching { history.lastSteps(session) }.getOrDefault(emptyList()) }
            .firstOrNull { it.isNotEmpty() }
            .orEmpty()
    }

    private fun advanceChain(
        run: QueuedTaskRun,
        ok: Boolean,
        result: String,
    ) {
        val template = run.request.templateSnapshot ?: return
        val index = run.request.stepIndex ?: return
        val chainId = run.request.chainId ?: return
        if (!canAdvanceChain(ok, result)) {
            queue.cancelChain(chainId)
            return
        }
        val next = index + 1
        if (next !in template.steps.indices) return
        queue.enqueue(nextStepRequest(run.request, template, next, chainId, result, ::buildStepPrompt))
    }

    private fun buildPrompt(
        task: AgentTask,
        notification: NotificationEntry?,
        event: DeviceEvent? = null,
    ): String =
        buildString {
            append("[Otomasyon görevi: ${task.name}. Kullanıcı şu an bakmıyor olabilir; sonucu kısa ve net yaz.]\n\n")
            append(task.prompt)
            notification?.let {
                append("\n\nTetikleyen bildirim:\n")
                append(
                    untrusted(
                        "notifications",
                        "${it.packageName} | ${it.title} | ${it.text}" + if (it.replyable) " | reply key=${it.key}" else "",
                    ),
                )
            }
            append(eventSuffix(event))
            task.condition?.takeIf { it.isNotBlank() }?.let { cond ->
                append("\n\n[Önceki sonuç: ${task.lastResult?.take(500) ?: "(yok)"}]")
                append(
                    "\n[Kullanıcı koşulu: $cond. Koşul bu kez sağlanmıyorsa tek satır \"koşul sağlanmadı\"" +
                        " yaz; sağlanıyorsa normal sonucu ver.]",
                )
            }
        }

    /**
     * One dsh call outside any task (e.g. the daily screen-memory summary), queued behind running tasks.
     * The engine saves every run as a chat: named runs show in the chat list, unnamed ones are removed instead.
     * It runs without tools: its prompts carry notification and screen text, which may contain injected instructions.
     * [routeOverride] runs on another route (the app passes the Hafif role, ROADMAP 3b-2); null keeps the task route.
     * An unset role was already resolved to the main route by the caller.
     */
    suspend fun oneShot(
        prompt: String,
        title: String?,
        routeOverride: dev.clavent.engine.DshRoute? = null,
    ): RunResult =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            mutex.withLock {
                runCatching {
                    invoke(backgroundPrompt(prompt), "", tools = false, routeOverride = routeOverride)
                }.getOrElse { RunResult(false, it.message ?: "", null) }
                    .also { r -> nameSession(r.sessionId, title) }
            }
        }

    /** A model-driven futures scan on dsh, restricted to the supplied order-free tool allow-list. */
    suspend fun scanRun(
        prompt: String,
        title: String,
        allowed: Set<String>,
    ): RunResult =
        kotlinx.coroutines.withContext(Dispatchers.IO) {
            mutex.withLock {
                if (taskEngine == null) {
                    return@withLock RunResult(false, "scan needs the dsh engine", null)
                }
                runCatching {
                    taskEngine.run("futures-scan", backgroundPrompt(prompt), allowed, TASK_TIMEOUT_SEC * 1000)
                }.getOrElse { RunResult(false, it.message ?: "", null) }
                    .also { r -> nameSession(r.sessionId, title) }
            }
        }

    /**
     * M-6/H3: queues the first step of a durable chain. Each next step is enqueued only after its predecessor succeeds,
     * with the previous answer handed over as data. The template snapshot and grants cannot change mid-chain.
     * [origin]: the chat it was started from (E2).
     */
    fun enqueueTemplate(
        t: TaskTemplate,
        origin: String? = null,
    ): QueuedTaskRun? {
        if (!validTemplate(t)) return null
        val chainId = UUID.randomUUID().toString()
        val route = dshRoute()
        _queueError.value = null
        return try {
            queue.enqueue(
                TaskRunRequest(
                    id = "template:${t.id}",
                    name = t.name,
                    prompt = buildStepPrompt(0, t.steps.size, t.steps.first(), null),
                    model = "",
                    routeProvider = route.provider,
                    routeModel = route.model,
                    routeEffort = route.effort,
                    allowedTools = t.allowedTools,
                    templateId = t.id,
                    stepIndex = 0,
                    chainId = chainId,
                    templateSnapshot = t,
                    originSession = origin,
                ),
            )
        } catch (e: Exception) {
            queueFailure(e)
            null
        }
    }

    fun enqueueBatch(
        name: String,
        prompt: String,
        items: List<String>,
        allowedTools: List<String>,
    ): List<QueuedTaskRun> {
        val cleanItems = items.map(String::trim).filter(String::isNotEmpty).take(BatchLimits.MAX_ITEMS)
        if (name.isBlank() || prompt.isBlank() || cleanItems.isEmpty()) return emptyList()
        val batchId = UUID.randomUUID().toString()
        val route = dshRoute()
        _queueError.value = null
        val requests =
            cleanItems.mapIndexed { index, item ->
                TaskRunRequest(
                    id = "batch:$batchId:$index",
                    name = "$name · ${index + 1}/${cleanItems.size}",
                    prompt = buildBatchPrompt(prompt, item).take(TaskQueue.MAX_PROMPT),
                    model = "",
                    routeProvider = route.provider,
                    routeModel = route.model,
                    routeEffort = route.effort,
                    allowedTools = allowedTools,
                    batchId = batchId,
                    itemIndex = index,
                )
            }
        return try {
            queue.enqueueAll(requests)
        } catch (e: Exception) {
            queueFailure(e)
            emptyList()
        }
    }

    /** M-6: a small per-step notification; deliberately separate from [notify] so task results are untouched. */
    private fun notifyTemplate(
        t: TaskTemplate,
        stepIndex: Int,
        r: RunResult,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_tasks), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val title = context.getString(R.string.tpl_notify_title, if (r.ok) "✓" else "⚠", t.name, stepIndex + 1)
        val safeResult = dev.clavent.diag.ContentRedaction.text(r.text)
        val n =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(title)
                .setSilent(quietHours())
                .setContentText(safeResult.take(200))
                .setAutoCancel(true)
                .build()
        manager.notify(TASK_BASE + (t.id.hashCode() and 0xFFFF), n)
        DiagLog.log(TAG, "Template '${t.name}' step ${stepIndex + 1} ${if (r.ok) "ok" else "failed"}")
    }

    /**
     * One-shot reminders also get an exact alarm (G-6, PLAN §14 O14): the loop needs a live process, the alarm fires
     * on time even between ticks and survives process death; it is rescheduled on every loop pass (so a reboot is
     * covered the next time the service runs). The loop and the alarm race around the due moment; the receiver
     * checks stillDue so only one of them posts.
     */
    private fun syncReminderAlarms() {
        val am = context.getSystemService(android.app.AlarmManager::class.java) ?: return
        store.all().filter { it.enabled && it.remindOnly && it.trigger.type == "once" }.forEach { task ->
            val at = Trigger.parseAt(task.trigger.at) ?: return@forEach
            val millis = at.atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            if (millis <= System.currentTimeMillis()) return@forEach
            // B2: an alarm the budget would refuse at its moment is not scheduled (battery/screen then are
            // unknown now, so only the task-local rules and that day's counters can refuse it here).
            val gate = wakeGate(task, at.toLocalDate(), isAlarmWake = true, batteryPercent = null)
            val skip = WakePolicy.decide(task, at, millis, gate)
            if (skip != null) {
                noteSkip(task, skip)
                return@forEach
            }
            val intent = alarmIntent(context, task.id)
            am.setExactAndAllowWhileIdle(
                android.app.AlarmManager.RTC_WAKEUP,
                millis,
                android.app.PendingIntent.getBroadcast(
                    context,
                    task.id.hashCode(),
                    intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
    }

    /**
     * Re-arms every alarm (B5): the per-task reminder alarms and the single next-wake alarm. The scheduler
     * tick calls this every pass, and the boot receiver calls it after a reboot, when every alarm is gone.
     */
    fun resyncAlarms() {
        runCatching { syncReminderAlarms() }.onFailure { DiagLog.error(TAG, "alarm sync", it) }
        runCatching { syncNextWakeAlarm() }.onFailure { DiagLog.error(TAG, "next wake alarm sync", it) }
    }

    /**
     * One exact alarm for the nearest future wake of the non-reminder timed tasks (B5): a dead process is
     * woken at the due moment instead of waiting for the next start, and AlarmReceiver's stillDue check
     * makes it agree with the loop. Reminder tasks keep their own per-task alarms above, so they are left
     * out here (one delivery counted twice would eat the alarm budget). A wake the budget would refuse at
     * its moment is not scheduled, like the reminder alarms. PendingIntent identity ignores extras, so the
     * empty-id intent below cancels the scheduled one.
     */
    private fun syncNextWakeAlarm() {
        val am = context.getSystemService(android.app.AlarmManager::class.java) ?: return
        val next =
            Schedule.nextWake(
                store.all().filterNot { it.remindOnly },
                LocalDateTime.now(),
                java.time.ZoneId.systemDefault(),
            )
        val pending =
            android.app.PendingIntent.getBroadcast(
                context,
                NEXT_WAKE_REQUEST,
                alarmIntent(context, next?.task?.id ?: ""),
                android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
            )
        val skip =
            next?.let { n ->
                val at =
                    LocalDateTime.ofInstant(
                        java.time.Instant.ofEpochMilli(n.atMillis),
                        java.time.ZoneId.systemDefault(),
                    )
                WakePolicy.decide(
                    n.task,
                    at,
                    n.atMillis,
                    wakeGate(n.task, at.toLocalDate(), isAlarmWake = true, batteryPercent = null),
                )
            }
        if (next == null || skip != null) {
            next?.let { skip?.let { reason -> noteSkip(it.task, reason) } }
            am.cancel(pending)
        } else {
            val intent = alarmIntent(context, next.task.id).putExtra(EXTRA_SCHEDULED_AT, next.atMillis)
            am.setExactAndAllowWhileIdle(
                android.app.AlarmManager.RTC_WAKEUP,
                next.atMillis,
                android.app.PendingIntent.getBroadcast(
                    context,
                    NEXT_WAKE_REQUEST,
                    intent,
                    android.app.PendingIntent.FLAG_UPDATE_CURRENT or android.app.PendingIntent.FLAG_IMMUTABLE,
                ),
            )
        }
    }

    /** [Trigger.describe] in the app's language. */
    fun describe(t: Trigger): String = t.describe { id, a -> context.getString(id, *a.toTypedArray()) }

    /** A string resource for the task tools (approval titles). */
    fun text(resId: Int): String = context.getString(resId)

    private fun nameSession(
        sessionId: String?,
        title: String?,
    ) {
        sessionId ?: return
        runCatching { if (title != null) history.rename(sessionId, title) else history.delete(sessionId) }
    }

    private suspend fun invoke(
        prompt: String,
        taskModel: String,
        tools: Boolean = true,
        taskId: String = "run",
        allowedTools: Set<String> = emptySet(),
        routeOverride: dev.clavent.engine.DshRoute? = null,
        onProcess: (Long, String) -> Unit = { _, _ -> },
    ): RunResult {
        val dsh = taskEngine ?: return RunResult(false, context.getString(R.string.task_engine_closed), null)
        return if (tools) {
            dsh.run(taskId, prompt, allowedTools, TASK_TIMEOUT_SEC * 1000, taskModel, routeOverride, onProcess)
        } else {
            dsh.run(
                taskId = "oneshot_${UUID.randomUUID().toString().take(8)}",
                prompt = backgroundPrompt(prompt),
                allowedTools = emptySet(),
                timeoutMs = TASK_TIMEOUT_SEC * 1000,
                taskModel = "",
                routeOverride = routeOverride,
                onProcessStarted = onProcess,
            )
        }
    }

    /**
     * The reminder notification (the task's text). Shared by the loop path and the exact alarm (G-6); its own
     * id range so a reminder never collides with a task result or the app's own notifications (O14).
     */
    fun postReminder(task: AgentTask) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL_REMINDERS, context.getString(R.string.channel_reminders), NotificationManager.IMPORTANCE_DEFAULT),
        )
        val open =
            android.app.PendingIntent.getActivity(
                context,
                40,
                openIntent(context),
                android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
            )
        val public =
            NotificationCompat.Builder(context, CHANNEL_REMINDERS)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.reminder_title))
                .setContentText(context.getString(R.string.reminder_public))
                .build()
        val n =
            NotificationCompat.Builder(context, CHANNEL_REMINDERS)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle(context.getString(R.string.reminder_title))
                .setContentText(task.prompt.take(200))
                .setStyle(NotificationCompat.BigTextStyle().bigText(task.prompt.take(3000)))
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(public)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        manager.notify(REMINDER_BASE + (task.id.hashCode() and 0xFFFF), n)
        // Never the text (rule 6).
        DiagLog.log(TAG, "reminder posted")
    }

    private fun remind(task: AgentTask) = postReminder(task)

    /** A feed task (İş 6) hands a successful result to the Proactive feed, unless its condition did not hold. */
    @Volatile var onFeedResult: (AgentTask, String) -> Unit = { _, _ -> }

    /** Öğrenen hafıza görev turları: the app's recall/extraction seam; null keeps task runs memory-free. */
    var memoryHook: TaskMemoryHook? = null

    private fun deliver(
        run: QueuedTaskRun,
        task: AgentTask?,
        outcome: RunResult,
    ) {
        if (run.request.quiet || conditionUnmetDeliverySuppressed(outcome.ok, outcome.text)) return
        // notify_user already posts through its own channel. Never post a second success notification.
        if (outcome.notifyCalled && outcome.ok) return
        if (outcome.needsAttention) {
            runCatching {
                val template = run.request.templateSnapshot
                if (template != null) {
                    notifyTemplate(template, run.request.stepIndex ?: 0, outcome)
                } else {
                    notifyResult(run.taskId, run.request.name, outcome.ok, outcome.text)
                }
            }.onFailure { DiagLog.log(TAG, "Task notification unavailable") }
        } else if (task?.deliver == AgentTask.DELIVER_FEED && !AgentTask.conditionUnmet(outcome.text)) {
            onFeedResult(task, outcome.text)
        }
    }

    fun notifyResult(
        id: String,
        name: String,
        ok: Boolean,
        result: String,
    ) {
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, context.getString(R.string.channel_tasks), NotificationManager.IMPORTANCE_DEFAULT),
        )
        // Quiet hours are global (E3: Settings › Notifications). The result is still in chat —
        // nameSession() keeps the CLI's run — only the notification is silenced, on the same channel.
        val quiet = quietHours()
        val safeResult = dev.clavent.diag.ContentRedaction.text(result)
        val builder =
            NotificationCompat.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_stat_clavent)
                .setContentTitle((if (ok) "✓ " else "⚠ ") + name)
                .setContentText(safeResult.take(200))
                .setStyle(NotificationCompat.BigTextStyle().bigText(safeResult.take(3000)))
                .setAutoCancel(true)
        if (quiet) builder.setSilent(true)
        manager.notify(1000 + (id.hashCode() and 0xFFF), builder.build())
    }

    /** One scheduler pass: reminder alarms, the connector tick, due timed tasks and finished-task cleanup. */
    private suspend fun schedulerTick(now: LocalDateTime) {
        // One-shot reminders also get exact alarms so they fire on time even between ticks (G-6).
        resyncAlarms()
        runCatching { connectorWiring.trigger(connectors, "tick")?.onTick(now) }
            .onFailure { DiagLog.error(TAG, "connector tick", it) }
        // E4: an idle-only task waits out a running chat turn; it stays due, so a later tick starts it.
        val busy = chatBusy()
        store.all().filter { Schedule.dueNow(it, now, busy) }.forEach { task ->
            val skip = wakeSkipFor(task, now, System.currentTimeMillis(), isAlarmWake = false)
            if (skip == null) {
                wakeLedger.recordWake(
                    task.id,
                    System.currentTimeMillis(),
                    java.time.ZoneId.systemDefault(),
                    batteryPercent(),
                )
                run(task.id, fromLoop = true)
            } else {
                noteSkip(task, skip)
            }
        }
        // Finished one-shot tasks go a week after they fired.
        val old = System.currentTimeMillis() - WEEK
        store.all().filter { isFinished(it) && it.lastRunAt < old }.forEach {
            store.delete(it.id)
            refresh()
        }
    }

    /**
     * The run's wake lock, bounded by the engine timeout plus a minute of margin (perf/keepalive-idle B):
     * [withShortWakeLock] releases it in finally, so the bound is only a backstop, never the plan.
     */
    private fun taskWakeLock(): WakeLockHandle {
        val lock =
            context.getSystemService(PowerManager::class.java)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "clavent:task")
        lock.acquire(WAKE_TIMEOUT_MS)
        return WakeLockHandle { if (lock.isHeld) runCatching { lock.release() } }
    }

    /** B1/B2 daily wake/alarm/run counters (`automation/wake-ledger.json`); Diagnostics reads this store. */
    val wakeLedger: WakeLedger = WakeLedger(java.io.File(context.filesDir, "automation"))

    /** The sticky battery level in percent, or null when the system reports none (B1 battery proxy input). */
    private fun batteryPercent(): Int? {
        val intent =
            context.registerReceiver(null, android.content.IntentFilter(android.content.Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(android.os.BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(android.os.BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level < 0 || scale <= 0) return null
        return (level * PERCENT / scale).coerceIn(0, PERCENT)
    }

    /** Whether the screen is on right now (B3 screen-off gate input for agent tasks). */
    private fun screenInteractive(): Boolean? = context.getSystemService(PowerManager::class.java)?.isInteractive

    private fun recordQueueFailure(e: Throwable): Int {
        if (e is TaskQueueFullException) {
            wakeLedger.recordQueueFull(null, System.currentTimeMillis(), java.time.ZoneId.systemDefault())
        }
        return if (e is TaskQueueFullException) R.string.queue_full else R.string.queue_error
    }

    private fun recordRunStart(task: AgentTask) {
        wakeLedger.recordRunStarted(
            task.id,
            System.currentTimeMillis(),
            java.time.ZoneId.systemDefault(),
            batteryPercent(),
        )
        if (task.lastSkipReason != null) {
            store.update(task.id) { it.copy(lastSkipReason = null) }
            refresh()
        }
    }

    private fun finishRun(
        run: QueuedTaskRun,
        outcome: RunResult,
        conditionUnmet: Boolean,
    ) {
        val (ok, result, sessionId) = outcome
        queue.finish(run.id, ok, result, sessionId, outcome.needsAttention)
        if (!mayRunFromSnapshot(run.request)) {
            val started = run.startedAt
            val durationMs = if (started != null && started > 0) System.currentTimeMillis() - started else null
            wakeLedger.recordRunFinished(
                run.taskId,
                System.currentTimeMillis(),
                java.time.ZoneId.systemDefault(),
                WakeRunOutcome(ok = ok, conditionUnmet = conditionUnmet, durationMs = durationMs),
                batteryPercent(),
            )
            applyBrakeAndAudit(run, ok, conditionUnmet)
            learnFromFinish(run, ok, result, conditionUnmet)
        }
    }

    /**
     * An alarm delivery (AlarmReceiver): counted even when the loop already ran the task (B1), and refused by the
     * B2 alarm budget when the day's alarms are spent — the delivery is recorded either way, the run is not started.
     */
    fun onAlarmDelivered(
        task: AgentTask,
        delayMs: Long?,
        atMillis: Long,
    ): WakeSkipReason? {
        val at =
            java.time.LocalDateTime.ofInstant(
                java.time.Instant.ofEpochMilli(atMillis),
                java.time.ZoneId.systemDefault(),
            )
        val skip = wakeSkipFor(task, at, atMillis, isAlarmWake = true)
        wakeLedger.recordAlarmDelivery(
            task.id,
            atMillis,
            java.time.ZoneId.systemDefault(),
            delayMs,
            batteryPercent(),
        )
        if (skip != null) noteSkip(task, skip)
        return skip
    }

    /** Today's gate for [task] from the ledger, with the caller's battery/screen readings (null: unknown). */
    private fun wakeGate(
        task: AgentTask,
        day: java.time.LocalDate,
        isAlarmWake: Boolean,
        batteryPercent: Int?,
        screenInteractive: Boolean? = null,
    ): WakeGate {
        val counters = wakeLedger.snapshot(task.id, day)
        return WakeGate(
            runsToday = counters.runs,
            alarmsToday = counters.alarms,
            batteryPercent = batteryPercent,
            screenInteractive = screenInteractive,
            isAlarmWake = isAlarmWake,
        )
    }

    /** The B2 verdict for an automatic wake now: budget refusal, or null to run. */
    private fun wakeSkipFor(
        task: AgentTask,
        now: LocalDateTime,
        nowMillis: Long,
        isAlarmWake: Boolean,
    ): WakeSkipReason? {
        // B7 master switch: while off, no agent task wakes automatically (user tasks never gated).
        if (TaskOrigin.isAgent(task) && !agentJobsEnabled()) return WakeSkipReason.AGENT_JOBS_OFF
        // Screen state gates only agent tasks (B3): a user-scheduled timed task is an explicit time whose
        // screen-off run (the morning briefing while asleep) is core behaviour and must not defer.
        val screen = if (TaskOrigin.isAgent(task)) screenInteractive() else null
        val gate =
            wakeGate(task, now.toLocalDate(), isAlarmWake = isAlarmWake, batteryPercent = batteryPercent(), screen)
        return WakePolicy.decide(task, now, nowMillis, gate)
    }

    /**
     * Records one skip episode: the ledger counter and the task's [AgentTask.lastSkipReason], once per distinct
     * reason — the 30-second tick must not rewrite the same refusal (or count it) on every pass.
     */
    private fun noteSkip(
        task: AgentTask,
        reason: WakeSkipReason,
    ) {
        // An expired task switches itself off (B3): re-enabling it in the list expires it again on the next tick.
        val alreadyNoted = task.lastSkipReason == reason.code && reason != WakeSkipReason.EXPIRED
        if (alreadyNoted) return
        wakeLedger.recordSkip(task.id, System.currentTimeMillis(), java.time.ZoneId.systemDefault())
        store.update(task.id) {
            it.copy(
                lastSkipReason = reason.code,
                enabled = if (reason == WakeSkipReason.EXPIRED) false else it.enabled,
            )
        }
        refresh()
        // B7: one content-free audit line per agent-task skip episode.
        if (TaskOrigin.isAgent(task)) {
            val counters = wakeLedger.snapshot(task.id, java.time.LocalDate.now())
            auditLine(TaskAudit.skipLine(task.id, reason.code, counters.runs, task.budget.maxRunsPerDay))
        }
    }

    /**
     * Whether [run] may enqueue this task: loop/notification (automatic) runs must still be due and inside the wake
     * budget; a manual run is the user's explicit "now" and is never budget-gated (it still counts in the ledger).
     */
    private fun mayAutoRun(
        task: AgentTask,
        viaNotification: Boolean,
        fromLoop: Boolean,
        viaEvent: Boolean = false,
    ): Boolean {
        val due = !fromLoop || stillDue(task, LocalDateTime.now())
        val automatic = viaNotification || fromLoop || viaEvent
        val skip =
            if (automatic && due) {
                wakeSkipFor(task, LocalDateTime.now(), System.currentTimeMillis(), isAlarmWake = false)
            } else {
                null
            }
        skip?.let { noteSkip(task, it) }
        return due && skip == null
    }

    /** B7 audit sink (the app's AuditLog); counts only, never content. Unset drops the lines (tests wire it). */
    var auditLine: (String) -> Unit = {}

    /** B7 master switch read (the app's setting); while false no agent task wakes automatically. */
    var agentJobsEnabled: () -> Boolean = { true }

    /** B6 device edges (the app's sources); collected from [start] once wired. */
    var deviceEvents: kotlinx.coroutines.flow.Flow<DeviceEvent> = kotlinx.coroutines.flow.emptyFlow()

    /** The app's one-call B6/B7 wiring (audit path, master-switch setting, device edges). */
    fun wireSelfScheduling(
        audit: (String) -> Unit,
        enabled: () -> Boolean,
        events: kotlinx.coroutines.flow.Flow<DeviceEvent>,
    ) {
        auditLine = audit
        agentJobsEnabled = enabled
        deviceEvents = events
    }

    private val lastEventKeyByTask = java.util.concurrent.ConcurrentHashMap<String, String>()

    /** B6: one matching edge starts each wanting task once (deduped by posting, then budget-gated). */
    private fun onDeviceEvent(event: DeviceEvent) {
        store.all().filter { it.enabled && EventMatcher.matches(it.trigger, event) }.forEach { task ->
            val key = EventMatcher.triggerKey(task.trigger, event)
            if (lastEventKeyByTask[task.id] == key) return@forEach
            lastEventKeyByTask[task.id] = key
            val skip = wakeSkipFor(task, LocalDateTime.now(), System.currentTimeMillis(), isAlarmWake = false)
            if (skip != null) {
                noteSkip(task, skip)
            } else {
                wakeLedger.recordWake(
                    task.id,
                    System.currentTimeMillis(),
                    java.time.ZoneId.systemDefault(),
                    batteryPercent(),
                )
                run(task.id, event = event)
            }
        }
    }

    /** B7: the master switch flipped — stamp/clear the visible reason on agent tasks and audit once. */
    fun onAgentJobsSwitch(on: Boolean) {
        val agents = store.all().filter { TaskOrigin.isAgent(it) }
        agents.forEach { task ->
            store.update(task.id) { current ->
                when {
                    !on -> current.copy(lastSkipReason = WakeSkipReason.AGENT_JOBS_OFF.code)
                    current.lastSkipReason == WakeSkipReason.AGENT_JOBS_OFF.code -> current.copy(lastSkipReason = null)
                    else -> current
                }
            }
        }
        auditLine(TaskAudit.agentJobsLine(on, agents.size))
        refresh()
    }

    /** B7: after a finished agent run — update the failure brake, then write the run's audit line. */
    private fun applyBrakeAndAudit(
        run: QueuedTaskRun,
        ok: Boolean,
        conditionUnmet: Boolean,
    ) {
        val task = store.all().firstOrNull { it.id == run.taskId } ?: return
        if (!TaskOrigin.isAgent(task)) return
        val braked = FailureBrake.afterFinish(task, ok)
        if (braked != task) store.update(task.id) { braked }
        val counters = wakeLedger.snapshot(task.id, java.time.LocalDate.now())
        auditLine(
            TaskAudit.runLine(
                RunAuditInput(
                    taskId = task.id,
                    triggerType = task.trigger.type,
                    eventKind = task.trigger.eventKind,
                    ok = ok,
                    conditionUnmet = conditionUnmet,
                    battery = batteryPercent(),
                    runs = counters.runs,
                    failures = counters.failures,
                ),
            ),
        )
        if (FailureBrake.tripped(task, ok)) auditLine(TaskAudit.pauseLine(task.id, braked.consecutiveFailures))
    }

    /** A re-enabled agent task starts with a clean brake (the auto-pause reason clears with it). */
    private fun resumedIfReenabled(t: AgentTask): AgentTask {
        val old = store.all().firstOrNull { it.id == t.id }
        return when {
            !t.enabled || !TaskOrigin.isAgent(t) || old == null -> t
            !old.enabled -> FailureBrake.resumed(t)
            else -> t
        }
    }

    /** The task prompt with the saved-memories recall in front (never breaks a run: best-effort). */
    private fun withRecall(prompt: String): String {
        val block = runCatching { memoryHook?.recall(prompt).orEmpty() }.getOrDefault("")
        return if (block.isBlank()) prompt else "$block\n\n$prompt"
    }

    /**
     * A plain task's finished run feeds learning memory off the queue's back (the extraction may
     * take seconds; the next queued run must not wait for it). Failed, cancelled (never reaches
     * [finishRun]), condition-unmet and reminder-only runs never learn, and the hook re-checks.
     * Content is never logged.
     */
    private fun learnFromFinish(
        run: QueuedTaskRun,
        ok: Boolean,
        result: String,
        conditionUnmet: Boolean,
    ) {
        val hook = memoryHook
        // What a goal reads on the web must not become a lasting memory of the user.
        if (hook == null || run.request.remindOnly || run.request.quiet) return
        if (!ok || conditionUnmet) return
        val taskId = run.request.id
        val prompt = run.request.prompt
        scope.launch {
            runCatching { hook.afterRun(taskId, prompt, result, ok) }
                .onFailure { DiagLog.log(TAG, "memory learn failed") }
        }
    }

    /** The B6 edge as untrusted prompt context (kind, package and notification title/text only). */
    private fun eventSuffix(event: DeviceEvent?): String {
        event ?: return ""
        val parts = listOfNotNull(event.packageName, event.title, event.text?.take(MAX_EVENT_TEXT))
        val body = parts.joinToString(" | ").ifBlank { event.kind }
        return "\n\nTetikleyen olay (${event.kind}):\n" + untrusted("device-event", body)
    }

    companion object {
        private const val PERCENT = 100
        private const val TAG = "task"
        private const val CHANNEL = "tasks"
        private const val CHANNEL_REMINDERS = "reminders"
        private const val WEEK = 7 * 86_400_000L

        /** Scheduler cadence while timed work is enabled, and the idle recheck cap while nothing is. */
        private const val SCHED_TICK_MS = 30_000L
        private const val SCHED_IDLE_RECHECK_MS = 5 * 60_000L

        /** A task run is a few engine calls at most; anything longer is a hang (Y3). */
        private const val TASK_TIMEOUT_SEC = 600L

        /** Wake-lock bound for one run: the engine timeout plus a minute of margin. */
        private const val WAKE_TIMEOUT_MS = (TASK_TIMEOUT_SEC + 60) * 1000L

        private const val BATCH_PACE_MS = 2_000L

        /** B6: how much of a triggering notification's text rides into the prompt (untrusted anyway). */
        private const val MAX_EVENT_TEXT = 300

        /** How long a SIGKILLed leftover tree gets to disappear before its survivors are watched instead. */
        private const val KILL_CONFIRM_MS = 2_000L

        /** SIGKILL, the signal the dsh task engine uses for a timed-out run's tree. */
        private const val SIGKILL = 9

        /** Notification id ranges: results and reminders never collide with each other or the app's own ids (O14). */
        const val TASK_BASE = 0x10000
        const val REMINDER_BASE = 0x30000

        /** The single next-wake alarm's PendingIntent request code (B5); reminder alarms use the task id hash. */
        const val NEXT_WAKE_REQUEST = 4711

        /** The scheduled wake moment (epoch ms) an alarm intent carries, for the ledger's delay metric (B5). */
        const val EXTRA_SCHEDULED_AT = "scheduledAtMillis"

        /** A one-shot task that has fired. */
        fun isFinished(t: AgentTask): Boolean = t.trigger.type == "once" && t.lastRunAt > 0

        /** Whether a run the loop queued is still wanted when it gets the lock (an earlier queued run may have done it). */
        fun stillDue(
            t: AgentTask,
            now: LocalDateTime,
            zone: java.time.ZoneId = java.time.ZoneId.systemDefault(),
        ): Boolean = t.enabled && t.trigger.isDue(now, t.lastRunAt, zone)
    }
}
