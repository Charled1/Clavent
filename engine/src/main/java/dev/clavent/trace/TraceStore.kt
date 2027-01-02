package dev.clavent.trace

import dev.clavent.diag.ContentRedaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

@Serializable
data class TraceStep(
    val at: Long,
    val kind: String,
    val name: String? = null,
    val detail: String? = null,
    val durationMs: Long? = null,
    val isError: Boolean = false,
)

/** How many times the model answered, and what it asked again with the same words. */
@Serializable
data class TracePace(
    val steps: Int,
    val again: Int = 0,
    val tool: String = "",
    val times: Int = 0,
)

@Serializable
data class TraceRun(
    val id: String,
    val engine: String,
    val title: String,
    val startedAt: Long,
    val endedAt: Long? = null,
    val tokens: Long = 0,
    val costUsd: Double? = null,
    val isError: Boolean = false,
    val steps: List<TraceStep> = emptyList(),
    /** Ended by the user's Stop, or left open by a process that died ([TraceStore.closeOrphans]); not a success. */
    val stopped: Boolean = false,
    val pace: TracePace? = null,
)

/**
 * Durable app-private traces. A compact index holds summaries; each run's detail file is byte-bounded and redacted.
 * All writes are atomic and callers on the UI thread should use [TraceRecorder], whose persistence queue runs on IO.
 */
class TraceStore(private val dir: File) {
    private val json = Json { ignoreUnknownKeys = true }
    private val idSafe = Regex("[A-Za-z0-9._-]+")
    private val indexFile = File(dir, "index.json")

    fun create(
        engine: String,
        title: String,
    ): TraceRun =
        TraceRun(
            "r-${System.currentTimeMillis()}-${UUID.randomUUID().toString().take(6)}",
            engine,
            ContentRedaction.text(title).take(120),
            System.currentTimeMillis(),
        )

    @Synchronized
    fun start(
        engine: String,
        title: String,
    ): TraceRun =
        create(engine, title).also { run ->
            put(run)
            prune()
        }

    /** Persist a run created by [TraceRecorder] without blocking its caller. */
    @Synchronized
    fun put(run: TraceRun) {
        dir.mkdirs()
        val clean = bounded(sanitize(run))
        write(clean.file(), json.encodeToString(TraceRun.serializer(), clean))
        updateIndex(clean.summary())
    }

    @Synchronized
    fun step(
        runId: String,
        step: TraceStep,
    ): TraceRun? {
        val run = get(runId) ?: return null
        val clean = step.copy(detail = step.detail?.let(ContentRedaction::text)?.take(MAX_DETAIL))
        val next = bounded(run.copy(steps = (run.steps + clean).takeLast(MAX_STEPS)))
        write(next.file(), json.encodeToString(TraceRun.serializer(), next))
        return next
    }

    @Synchronized
    fun finish(
        runId: String,
        tokens: Long = 0,
        costUsd: Double? = null,
        isError: Boolean = false,
        stopped: Boolean = false,
    ): TraceRun? {
        val run = get(runId) ?: return null
        val next =
            run.copy(
                endedAt = System.currentTimeMillis(),
                tokens = tokens.coerceAtLeast(0),
                costUsd = costUsd,
                isError = isError,
                stopped = stopped,
            )
        write(next.file(), json.encodeToString(TraceRun.serializer(), next))
        updateIndex(next.summary())
        return next
    }

    @Synchronized
    fun pace(
        runId: String,
        pace: TracePace,
    ) {
        val run = get(runId) ?: return
        write(run.file(), json.encodeToString(TraceRun.serializer(), run.copy(pace = pace)))
    }

    /**
     * Runs still open from an earlier process (killed mid-turn) never get a finish: without this they count up from
     * their start forever. Each is closed as stopped at its file's last write, the last moment it was known to run.
     */
    @Synchronized
    fun closeOrphans() {
        list().filter { it.endedAt == null }.forEach { summary ->
            val file = summary.id.file() ?: return@forEach
            val run = get(summary.id) ?: return@forEach
            val next = run.copy(endedAt = file.lastModified().coerceAtLeast(run.startedAt), stopped = true)
            write(file, json.encodeToString(TraceRun.serializer(), next))
            updateIndex(next.summary())
        }
    }

    /** Summaries only: listing never decodes hundreds of detailed step files. */
    @Synchronized
    fun list(): List<TraceRun> {
        if (!dir.isDirectory) return emptyList()
        val indexed =
            runCatching { json.decodeFromString<List<TraceRun>>(indexFile.readText()) }.getOrNull()
        if (indexed == null) {
            val rebuilt =
                (dir.listFiles { f -> f.extension == "json" && f != indexFile } ?: emptyArray())
                    .mapNotNull { get(it.nameWithoutExtension)?.summary() }
                    .sortedByDescending(TraceRun::startedAt)
            writeIndex(rebuilt)
            return rebuilt
        }
        return indexed.filter { it.id.file()?.isFile == true }.sortedByDescending(TraceRun::startedAt)
    }

    @Synchronized
    fun get(id: String): TraceRun? =
        id.file()?.takeIf(File::isFile)?.let { file ->
            runCatching { sanitize(json.decodeFromString<TraceRun>(file.readText())) }.getOrNull()
        }

    private fun updateIndex(run: TraceRun) {
        val next = (list().filterNot { it.id == run.id } + run.summary()).sortedByDescending(TraceRun::startedAt).take(MAX_RUNS)
        writeIndex(next)
    }

    private fun writeIndex(runs: List<TraceRun>) =
        write(
            indexFile,
            json.encodeToString(ListSerializer(TraceRun.serializer()), runs),
        )

    private fun prune() {
        val removed = list().drop(MAX_RUNS)
        if (removed.isEmpty()) return
        removed.forEach { it.id.file()?.delete() }
        writeIndex(list().filterNot { removedRun -> removed.any { it.id == removedRun.id } })
    }

    private fun sanitize(run: TraceRun) =
        run.copy(
            title = ContentRedaction.text(run.title).take(MAX_TITLE),
            steps = run.steps.map { step -> step.copy(detail = step.detail?.let(ContentRedaction::text)?.take(MAX_DETAIL)) },
        )

    private fun bounded(run: TraceRun): TraceRun {
        var steps = run.steps
        var encoded = json.encodeToString(TraceRun.serializer(), run.copy(steps = steps))
        while (encoded.toByteArray().size > MAX_FILE_BYTES && steps.size > 1) {
            steps = steps.drop(1)
            encoded = json.encodeToString(TraceRun.serializer(), run.copy(steps = steps))
        }
        return run.copy(steps = steps)
    }

    private fun write(
        file: File,
        text: String,
    ) {
        dir.mkdirs()
        val tmp = File(dir, ".${file.name}.tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    private fun String.file(): File? = if (idSafe.matches(this) && this != "." && this != "..") File(dir, "$this.json") else null

    private fun TraceRun.file(): File = File(dir, "$id.json")

    private fun TraceRun.summary() = copy(steps = emptyList())

    companion object {
        const val MAX_RUNS = 100
        const val MAX_STEPS = 500
        const val MAX_DETAIL = 2_000
        const val MAX_TITLE = 120
        const val MAX_FILE_BYTES = 512_000
    }
}

/** Non-blocking live view over [TraceStore]. Persistence is ordered on one IO consumer and failures never break chat. */
class TraceRecorder(private val store: TraceStore) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val writes = Channel<() -> Unit>(Channel.UNLIMITED)
    private val stateLock = Any()
    private val retained = mutableListOf<TraceRun>()
    private val active = ConcurrentHashMap<String, TraceRun>()
    private val _runs = MutableStateFlow<List<TraceRun>>(emptyList())
    val runs: StateFlow<List<TraceRun>> = _runs

    init {
        scope.launch {
            for (write in writes) runCatching(write)
        }
        enqueue {
            synchronized(stateLock) {
                store.closeOrphans()
                retained += store.list()
                publish()
            }
        }
    }

    fun start(
        engine: String,
        title: String,
    ): String =
        store.create(engine, title).also { run ->
            // G1/D9: register + persist-enqueue under one lock so a step can never be
            // enqueued ahead of the run it belongs to.
            synchronized(stateLock) {
                active[run.id] = run
                publish()
                enqueue { store.put(run) }
            }
        }.id

    fun step(
        runId: String,
        step: TraceStep,
    ) {
        val clean = step.copy(detail = step.detail?.let(ContentRedaction::text)?.take(TraceStore.MAX_DETAIL))
        // G1/D9: read-modify-write + persist-enqueue are atomic under stateLock; concurrent
        // steps no longer overwrite each other's live copy, and a step racing finish either
        // lands wholly before it (active still holds the run) or is ignored (already removed).
        synchronized(stateLock) {
            val run = active[runId] ?: return
            active[runId] = run.copy(steps = (run.steps + clean).takeLast(TraceStore.MAX_STEPS))
            publish()
            enqueue { store.step(runId, clean) }
        }
    }

    /** How far a run is; the newest word replaces the one before. */
    fun pace(
        runId: String,
        pace: TracePace,
    ) {
        synchronized(stateLock) {
            val run = active[runId] ?: return
            active[runId] = run.copy(pace = pace)
            publish()
            enqueue { store.pace(runId, pace) }
        }
    }

    fun finish(
        runId: String,
        tokens: Long = 0,
        costUsd: Double? = null,
        isError: Boolean = false,
        stopped: Boolean = false,
    ) {
        synchronized(stateLock) {
            val run = active.remove(runId) ?: return
            val done =
                run.copy(
                    endedAt = System.currentTimeMillis(),
                    tokens = tokens,
                    costUsd = costUsd,
                    isError = isError,
                    stopped = stopped,
                )
            retained += done
            publish()
            enqueue { store.finish(runId, tokens, costUsd, isError, stopped) }
        }
    }

    fun get(id: String): TraceRun? = active[id] ?: store.get(id)

    private fun enqueue(block: () -> Unit) {
        writes.trySend(block)
    }

    @Synchronized
    private fun publish() {
        _runs.value = (retained + active.values).distinctBy(TraceRun::id).sortedByDescending(TraceRun::startedAt).take(TraceStore.MAX_RUNS)
    }
}
