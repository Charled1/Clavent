package dev.clavent.tools.own

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** One real job a tool did: whether it finished, why not, how long it took and what it wrote on the phone. */
@Serializable
data class OwnRun(
    val at: Long,
    val version: Int,
    val ms: Long,
    val ok: Boolean,
    val why: String = "",
    val wrote: List<String> = emptyList(),
)

/** The version in use kept stopping, so the store went back to an approved one before it. */
@Serializable
data class OwnTurn(
    val from: Int,
    val to: Int,
    val at: Long,
)

/** Everything about one tool: the version in use, the one waiting for the user, the ones before, and its last jobs. */
@Serializable
data class OwnShelf(
    val id: String,
    val live: OwnTool? = null,
    val waiting: OwnTool? = null,
    val older: List<OwnTool> = emptyList(),
    val on: Boolean = true,
    val runs: List<OwnRun> = emptyList(),
    /** [OwnTool.mark] of what the user said no to, so the same text is not brought again. */
    val refused: List<String> = emptyList(),
    /** When [live] came into use: jobs before it do not speak for it. */
    val since: Long = 0,
    val turned: OwnTurn? = null,
) {
    /** The tool a page shows: the one in use, or the one that wants to be. */
    val shown: OwnTool? get() = live ?: waiting

    /** The version in use stopped too often lately. */
    val stumbles: Boolean
        get() = runs.filter { it.version == live?.version && it.at >= since }.takeLast(LOOK_BACK).count { !it.ok } >= MAX_STOPS

    /** In use, but without a job for [REST_DAYS] days. Nothing is deleted; the next job wakes it. */
    fun rests(now: Long): Boolean {
        val used = maxOf(since, live?.writtenAt ?: 0, runs.lastOrNull()?.at ?: 0)
        return live != null && on && now - used > REST_DAYS * DAY_MS
    }

    companion object {
        const val LOOK_BACK = 10
        const val MAX_STOPS = 3
        const val REST_DAYS = 60
        private const val DAY_MS = 86_400_000L
    }
}

private const val KEEP_RUNS = 40
private const val KEEP_OLDER = 2
private const val KEEP_REFUSED = 10
private const val MAX_WAITING = 5
private const val MAX_TOOLS = 40

/**
 * Tools the agent wrote, one file each in [dir] (`files/own-tools`, closed to the engine's file and shell tools). The
 * agent only ever puts one into waiting; [approve] is called by the screen, with the mark of the text it showed.
 */
class OwnToolStore(
    private val dir: File,
    private val now: () -> Long = System::currentTimeMillis,
) {
    enum class Approval { DONE, CHANGED, MISSING }

    private val _shelves = MutableStateFlow<List<OwnShelf>>(emptyList())
    private var read = false

    /** The latest state for screens; [all] fills it on first use. */
    val shelves: StateFlow<List<OwnShelf>> get() = _shelves

    @Synchronized
    fun all(): List<OwnShelf> {
        if (!read) {
            val files = dir.listFiles { f -> f.isFile && f.name.endsWith(SUFFIX) }.orEmpty()
            _shelves.value = files.mapNotNull { f -> runCatching { OwnTool.json.decodeFromString<OwnShelf>(f.readText()) }.getOrNull() }.sortedBy { it.id }
            read = true
        }
        return _shelves.value
    }

    fun find(id: String): OwnShelf? = all().firstOrNull { it.id == id }

    /** Puts [tool] in front of the user. Null when it waits now; otherwise why it does not. */
    @Synchronized
    fun propose(tool: OwnTool): String? {
        val shelf = find(tool.id) ?: OwnShelf(tool.id)
        val others = all().filter { it.id != tool.id }
        val problem =
            OwnToolRules.problem(tool) ?: when {
                tool.mark in shelf.refused -> "the user already said no to exactly this tool"
                tool.mark == shelf.live?.mark -> "this version is already in use"
                others.count { it.waiting != null } >= MAX_WAITING -> "$MAX_WAITING tools already wait for the user; let them decide first"
                others.size >= MAX_TOOLS -> "there are already $MAX_TOOLS tools; the user has to remove one first"
                else -> null
            }
        if (problem == null) put(shelf.copy(waiting = tool.copy(version = nextVersion(shelf), writtenAt = now())))
        return problem
    }

    /** The user's yes, for the text with the mark [read]: a yes is for what was on the screen, not for a name. */
    @Synchronized
    fun approve(
        id: String,
        read: String,
    ): Approval {
        val shelf = find(id)
        val tool = shelf?.waiting ?: return Approval.MISSING
        if (tool.mark != read) return Approval.CHANGED
        val older = (listOfNotNull(shelf.live) + shelf.older).take(KEEP_OLDER)
        put(shelf.copy(live = tool, waiting = null, older = older, on = true, since = now(), turned = null))
        return Approval.DONE
    }

    /** The user's no. A tool that was never used leaves only the mark of the refused text. */
    @Synchronized
    fun turnDown(id: String) {
        val shelf = find(id) ?: return
        val mark = shelf.waiting?.mark ?: return
        put(shelf.copy(waiting = null, refused = (shelf.refused - mark + mark).takeLast(KEEP_REFUSED)))
    }

    @Synchronized
    fun setOn(
        id: String,
        on: Boolean,
    ) {
        find(id)?.let { put(it.copy(on = on)) }
    }

    /** Back to an earlier version the user had approved; the present one stays next to it. */
    @Synchronized
    fun back(
        id: String,
        version: Int,
    ): Boolean {
        val shelf = find(id) ?: return false
        val live = shelf.live
        val old = shelf.older.firstOrNull { it.version == version }
        if (live == null || old == null) return false
        put(swapped(shelf, live, old))
        return true
    }

    private fun swapped(
        shelf: OwnShelf,
        live: OwnTool,
        old: OwnTool,
    ) = shelf.copy(live = old, older = (listOf(live) + (shelf.older - old)).sortedByDescending { it.version }, since = now(), turned = null)

    @Synchronized
    fun remove(id: String): Boolean {
        val shelf = find(id) ?: return false
        file(shelf.id).delete()
        _shelves.value = _shelves.value.filter { it.id != id }
        return true
    }

    /** Keeps the job; a version that stops too often gives way to the newest approved one before it, never to a later one. */
    @Synchronized
    fun record(
        id: String,
        run: OwnRun,
    ) {
        val shelf = find(id)?.let { it.copy(runs = (it.runs + run).takeLast(KEEP_RUNS)) } ?: return
        val live = shelf.live
        val old = shelf.older.filter { live != null && it.version < live.version }.maxByOrNull { it.version }
        if (live == null || old == null || !shelf.stumbles) put(shelf) else put(swapped(shelf, live, old).copy(turned = OwnTurn(live.version, old.version, now())))
    }

    /** Offers the tools that come with the app, each one time ever: a no or a removal is final. */
    @Synchronized
    fun offer(tools: List<OwnTool>) {
        val list = File(dir, OFFERED)
        val before = runCatching { list.readLines().toSet() }.getOrDefault(emptySet())
        val fresh = tools.filter { it.id !in before && find(it.id) == null }
        if (fresh.isEmpty()) return
        fresh.forEach { propose(it) }
        dir.mkdirs()
        list.writeText((before + fresh.map { it.id }).joinToString("\n"))
    }

    private fun nextVersion(shelf: OwnShelf): Int = (shelf.older + listOfNotNull(shelf.live)).maxOfOrNull { it.version }.let { (it ?: 0) + 1 }

    private fun put(shelf: OwnShelf) {
        dir.mkdirs()
        val tmp = File(dir, shelf.id + ".tmp")
        tmp.writeText(OwnTool.json.encodeToString(shelf))
        Files.move(tmp.toPath(), file(shelf.id).toPath(), StandardCopyOption.REPLACE_EXISTING)
        _shelves.value = (_shelves.value.filter { it.id != shelf.id } + shelf).sortedBy { it.id }
    }

    private fun file(id: String) = File(dir, id + SUFFIX)

    private companion object {
        const val SUFFIX = ".json"
        const val OFFERED = "offered.txt"
    }
}
