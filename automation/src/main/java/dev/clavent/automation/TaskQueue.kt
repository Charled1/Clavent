package dev.clavent.automation

import dev.clavent.diag.ContentRedaction
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
enum class TaskRunState { QUEUED, RUNNING, SUCCEEDED, FAILED, CANCELLED }

/** Immutable task inputs captured at enqueue time; later task/template edits cannot change a queued run's authority. */
@Serializable
data class TaskRunRequest(
    val id: String,
    val name: String,
    val prompt: String,
    val model: String,
    /** Engine and resolved route are frozen with the queued work. */
    val engine: String = "dsh",
    val routeProvider: String? = null,
    val routeModel: String? = null,
    val routeEffort: String? = null,
    val chatModel: String = "",
    val effort: String = "",
    val allowedTools: List<String> = emptyList(),
    val remindOnly: Boolean = false,
    val triggerKey: String? = null,
    val templateId: String? = null,
    val stepIndex: Int? = null,
    val batchId: String? = null,
    val itemIndex: Int? = null,
    /** One durable multi-step chain; distinct from the reusable template id. */
    val chainId: String? = null,
    /** Immutable template version captured for this chain. */
    val templateSnapshot: TaskTemplate? = null,
    /** E2: the chat this run was started from (null: unknown or not from a chat). */
    val originSession: String? = null,
    /** A goal's work turn (ADR-0106): its own list of tools and nothing added, no result notification, never run again by hand. */
    val quiet: Boolean = false,
    val urgent: Boolean = false,
)

@Serializable
data class QueuedTaskRun(
    val id: String,
    val taskId: String,
    val request: TaskRunRequest,
    val state: TaskRunState,
    val createdAt: Long,
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val result: String? = null,
    val sessionId: String? = null,
    /** Stable FIFO order even when several items are created in the same millisecond. */
    val sequence: Long = 0,
    val processes: List<ProcessIdentity> = emptyList(),
    val attention: Boolean = false,
    val retryOf: String? = null,
) {
    val needsAttention: Boolean get() = state == TaskRunState.FAILED || (state == TaskRunState.SUCCEEDED && attention)
}

class TaskQueueCorruptException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

class TaskQueueFullException(message: String = "task queue is full") : IllegalStateException(message)

/**
 * Durable priority queue (FIFO within each priority) plus bounded run ledger. A crashed RUNNING item is failed, never silently re-executed.
 *
 * The persisted history is read lazily on first access ([ensureLoaded]), never in the constructor: the queue
 * is built while the app starts on the main thread, and the first real access (the runner's IO loop, a tool
 * call, the automation screen) pays the read instead. Corrupt storage still fails closed on mutation.
 */
class TaskQueue(
    dir: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val file = File(dir, "task-queue.json")
    private val backup = File(dir, "task-queue.json.bak")
    private val json = Json { ignoreUnknownKeys = true }
    private val _runs = MutableStateFlow<List<QueuedTaskRun>>(emptyList())

    /** Loads the persisted history on first access; the flow itself is the same one as before the lazy split. */
    val runs: StateFlow<List<QueuedTaskRun>>
        get() {
            ensureLoaded()
            return _runs
        }

    private var sequence = 0L
    private var loadAttempted = false
    private var loadFailure: Throwable? = null

    /** Reads the queue file exactly once, on whichever thread first touches the queue. */
    @Synchronized
    fun ensureLoaded() {
        if (loadAttempted) return
        loadAttempted = true
        val loaded = runCatching { read() }
        loaded
            .onSuccess {
                _runs.value = it
                sequence = it.maxOfOrNull(QueuedTaskRun::sequence) ?: 0L
            }.onFailure { loadFailure = it }
    }

    @Synchronized
    fun enqueue(request: TaskRunRequest): QueuedTaskRun {
        ensureReadable()
        val clean = clean(request)
        if (clean.triggerKey != null) {
            _runs.value
                .firstOrNull { it.taskId == clean.id && it.request.triggerKey == clean.triggerKey && it.state.active }
                ?.let { return it }
        }
        if (_runs.value.count { it.state.active } >= MAX_PENDING) throw TaskQueueFullException()
        val run = QueuedTaskRun(UUID.randomUUID().toString(), clean.id, clean, TaskRunState.QUEUED, now(), sequence = ++sequence)
        save(listOf(run) + _runs.value)
        return run
    }

    /** Atomically enqueue a batch; returned items follow input order while persisted display order stays newest-first. */
    @Synchronized
    fun enqueueAll(requests: List<TaskRunRequest>): List<QueuedTaskRun> {
        ensureReadable()
        if (requests.isEmpty()) return emptyList()
        val added = mutableListOf<QueuedTaskRun>()
        requests.forEach { raw ->
            val request = clean(raw)
            val duplicate =
                (_runs.value + added).firstOrNull {
                    request.triggerKey != null && it.taskId == request.id && it.request.triggerKey == request.triggerKey && it.state.active
                }
            if (duplicate != null) {
                added += duplicate
            } else {
                added += QueuedTaskRun(UUID.randomUUID().toString(), request.id, request, TaskRunState.QUEUED, now(), sequence = ++sequence)
            }
        }
        val fresh = added.filter { run -> (_runs.value + added).count { it.id == run.id } == 1 }
        if (_runs.value.count { it.state.active } + fresh.size > MAX_PENDING) throw TaskQueueFullException()
        if (fresh.isNotEmpty()) save(fresh.asReversed() + _runs.value)
        val kept = _runs.value.map { it.id }.toSet()
        return added.filter { it.id in kept }
    }

    /** Oldest queued first; the persisted list itself is newest first for the UI. */
    fun pending(): List<QueuedTaskRun> {
        ensureLoaded()
        return _runs.value.filter { it.state == TaskRunState.QUEUED }.sortedWith(compareByDescending<QueuedTaskRun> { it.request.urgent }.thenBy { it.sequence })
    }

    @Synchronized
    fun markRunning(id: String): QueuedTaskRun? {
        ensureReadable()
        val run = _runs.value.firstOrNull { it.id == id && it.state == TaskRunState.QUEUED } ?: return null
        val next = run.copy(state = TaskRunState.RUNNING, startedAt = now())
        save(_runs.value.map { if (it.id == id) next else it })
        return next
    }

    @Synchronized
    fun finish(
        id: String,
        ok: Boolean,
        result: String,
        sessionId: String? = null,
        attention: Boolean = false,
    ): QueuedTaskRun? {
        ensureReadable()
        val run = _runs.value.firstOrNull { it.id == id && it.state == TaskRunState.RUNNING } ?: return null
        val next =
            run.copy(
                state = if (ok) TaskRunState.SUCCEEDED else TaskRunState.FAILED,
                endedAt = now(),
                result = ContentRedaction.text(result).take(MAX_RESULT),
                sessionId = sessionId ?: run.sessionId,
                attention = attention,
            )
        save(_runs.value.map { if (it.id == id) next else it })
        return next
    }

    /** Keeps the engine session of a RUNNING run, so a retry can read what that attempt had finished. */
    @Synchronized
    fun attachSession(
        id: String,
        sessionId: String,
    ) {
        ensureReadable()
        if (_runs.value.none { it.id == id && it.state == TaskRunState.RUNNING }) return
        save(_runs.value.map { if (it.id == id) it.copy(sessionId = sessionId) else it })
    }

    @Synchronized
    fun attachProcess(
        id: String,
        identity: ProcessIdentity,
    ): QueuedTaskRun? {
        ensureReadable()
        val run = _runs.value.firstOrNull { it.id == id && it.state == TaskRunState.RUNNING } ?: return null
        val next = run.copy(processes = (run.processes + identity).distinctBy { it.pid to it.startTime })
        save(_runs.value.map { if (it.id == id) next else it })
        return next
    }

    fun interrupted(): List<QueuedTaskRun> {
        ensureLoaded()
        return _runs.value.filter { it.state == TaskRunState.RUNNING }
    }

    @Synchronized
    fun cancel(id: String): Boolean {
        ensureReadable()
        val run = _runs.value.firstOrNull { it.id == id && it.state == TaskRunState.QUEUED } ?: return false
        save(_runs.value.map { if (it.id == id) run.copy(state = TaskRunState.CANCELLED, endedAt = now()) else it })
        return true
    }

    /**
     * Ends a RUNNING run as CANCELLED (report B): the caller was cancelled mid-flight, which is a stop,
     * not a failure — recording FAILED would send a false failure notification and dirty the statistics.
     * Cancel queued successors in the same snapshot so a stopped chain cannot resume on restart.
     * Returns the updated run, or null when [id] is not running.
     */
    @Synchronized
    fun cancelRunning(
        id: String,
        result: String = "cancelled",
    ): QueuedTaskRun? {
        ensureReadable()
        val run = _runs.value.firstOrNull { it.id == id && it.state == TaskRunState.RUNNING } ?: return null
        val next =
            run.copy(
                state = TaskRunState.CANCELLED,
                endedAt = now(),
                result = ContentRedaction.text(result).take(MAX_RESULT),
            )
        val chain = run.request.chainId
        save(
            _runs.value.map { item ->
                when {
                    item.id == id -> next
                    chain != null && item.request.chainId == chain && item.state == TaskRunState.QUEUED ->
                        item.copy(state = TaskRunState.CANCELLED, endedAt = next.endedAt)
                    else -> item
                }
            },
        )
        return next
    }

    @Synchronized
    fun retry(id: String): QueuedTaskRun? {
        ensureReadable()
        val run =
            _runs.value.firstOrNull {
                it.id == id && (it.state == TaskRunState.FAILED || it.state == TaskRunState.CANCELLED)
            } ?: return null
        if (_runs.value.count { it.state.active } >= MAX_PENDING) throw TaskQueueFullException()
        // One successor per attempt, even after restart. Retry the latest failure to continue a chain.
        if (_runs.value.any { it.retryOf == id }) return null
        val next =
            QueuedTaskRun(
                UUID.randomUUID().toString(),
                run.taskId,
                run.request,
                TaskRunState.QUEUED,
                now(),
                sequence = ++sequence,
                retryOf = id,
            )
        save(listOf(next) + _runs.value)
        return next
    }

    @Synchronized
    fun cancelTask(taskId: String): Int {
        ensureReadable()
        var count = 0
        save(
            _runs.value.map { run ->
                if (run.taskId == taskId && run.state == TaskRunState.QUEUED) {
                    count++
                    run.copy(state = TaskRunState.CANCELLED, endedAt = now())
                } else {
                    run
                }
            },
        )
        return count
    }

    @Synchronized
    fun cancelChain(chainId: String): Int {
        ensureReadable()
        var count = 0
        save(
            _runs.value.map { run ->
                if (run.request.chainId == chainId && run.state == TaskRunState.QUEUED) {
                    count++
                    run.copy(state = TaskRunState.CANCELLED, endedAt = now())
                } else {
                    run
                }
            },
        )
        return count
    }

    @Synchronized
    fun recoverInterrupted(): Int {
        ensureReadable()
        var count = 0
        val interruptedChains = _runs.value.filter { it.state == TaskRunState.RUNNING }.mapNotNull { it.request.chainId }.toSet()
        save(
            _runs.value.map { run ->
                when {
                    run.state == TaskRunState.RUNNING -> {
                        count++
                        run.copy(
                            state = TaskRunState.FAILED,
                            endedAt = now(),
                            result = "interrupted: process ended before a result was recorded",
                        )
                    }
                    run.state == TaskRunState.QUEUED && run.request.chainId in interruptedChains ->
                        run.copy(state = TaskRunState.CANCELLED, endedAt = now(), result = "cancelled: previous chain step was interrupted")
                    else -> run
                }
            },
        )
        return count
    }

    fun history(limit: Int = 50): List<QueuedTaskRun> {
        ensureLoaded()
        return _runs.value.take(limit.coerceIn(0, MAX_RUNS))
    }

    private fun read(): List<QueuedTaskRun> {
        if (!file.exists()) return emptyList()
        return try {
            decode(file)
        } catch (primary: Exception) {
            if (!backup.exists()) throw TaskQueueCorruptException("task queue is unreadable and has no backup", primary)
            try {
                decode(backup).also { writeAtomic(file, json.encodeToString(it)) }
            } catch (secondary: Exception) {
                throw TaskQueueCorruptException("task queue and backup are unreadable", secondary)
            }
        }
    }

    private fun decode(file: File): List<QueuedTaskRun> = runCatching { json.decodeFromString<List<QueuedTaskRun>>(file.readText()) }.getOrElse { throw it }

    private fun save(runs: List<QueuedTaskRun>) {
        val active = runs.filter { it.state == TaskRunState.QUEUED || it.state == TaskRunState.RUNNING }
        val terminal = runs.filterNot { it.state.active }.take(MAX_HISTORY)
        val bounded = (active + terminal).sortedByDescending(QueuedTaskRun::sequence)
        val encoded = json.encodeToString(bounded)
        // The primary file is the commit point. A backup failure is best-effort and never leaves memory stale.
        writeAtomic(file, encoded)
        runCatching { writeAtomic(backup, encoded) }
        _runs.value = bounded
    }

    private fun writeAtomic(
        target: File,
        text: String,
    ) {
        target.parentFile?.mkdirs()
        val tmp = File(target.parentFile, ".${target.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    private fun clean(request: TaskRunRequest) =
        request.copy(
            id = request.id.trim().take(100).ifBlank { "task" },
            name = ContentRedaction.text(request.name.trim()).take(200).ifBlank { "Task" },
            prompt = ContentRedaction.text(request.prompt).take(MAX_PROMPT),
            model = request.model.take(100),
            engine = request.engine.take(30),
            routeProvider = request.routeProvider?.take(100),
            routeModel = request.routeModel?.take(150),
            routeEffort = request.routeEffort?.take(30),
            chatModel = request.chatModel.take(150),
            effort = request.effort.take(30),
            allowedTools = request.allowedTools.distinct().take(MAX_TOOLS),
            triggerKey = request.triggerKey?.take(300),
            chainId = request.chainId?.take(100),
            templateSnapshot =
                request.templateSnapshot?.let { template ->
                    template.copy(
                        id = template.id.take(100),
                        name = template.name.take(200),
                        steps =
                            template.steps.take(TemplateStore.MAX_STEPS).map {
                                    step ->
                                step.copy(
                                    name = ContentRedaction.text(step.name).take(200),
                                    prompt = ContentRedaction.text(step.prompt).take(20_000),
                                )
                            },
                        allowedTools = template.allowedTools.distinct().take(MAX_TOOLS),
                    )
                },
        )

    private fun ensureReadable() {
        ensureLoaded()
        loadFailure?.let { throw it }
    }

    private val TaskRunState.active get() = this == TaskRunState.QUEUED || this == TaskRunState.RUNNING

    companion object {
        const val MAX_PENDING = 200
        const val MAX_HISTORY = 500
        const val MAX_RUNS = MAX_HISTORY + MAX_PENDING
        const val MAX_PROMPT = 100_000
        const val MAX_TOOLS = 100
        const val MAX_RESULT = 4_000
    }
}
