package dev.clavent.memory

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.decodeFromJsonElement
import java.io.File

/** What kind of failure a lesson is about (plugin-guard/lessons.js). */
@Serializable
enum class LessonKind {
    /** The tool does not work on this site, app or file type. */
    @SerialName("place")
    PLACE,

    /** The call was malformed; one with other arguments went through. */
    @SerialName("args")
    ARGS,

    /** The shell has no such command. */
    @SerialName("command")
    COMMAND,

    /** There is no such tool. */
    @SerialName("tool")
    TOOL,

    /** The agent's own sentence after a failure it got past. */
    @SerialName("told")
    TOLD,

    /** Why a piece of work was closed as not done. */
    @SerialName("blocked")
    BLOCKED,

    @SerialName("method")
    METHOD,
}

/** One lesson, with tool names as the app shows them. Empty strings where a kind has no such part. */
data class Lesson(
    val id: String,
    val kind: LessonKind,
    val tool: String,
    val where: String,
    val error: String,
    /** The tool that did the job instead. */
    val worked: String,
    /** The argument names of the call that went through. */
    val workedWith: List<String>,
    val say: String,
    /** In how many turns it happened. */
    val count: Int,
    val lastAt: Long,
    val wins: Int = 0,
)

/**
 * The app's side of the lessons the agent keeps from its failures (ADR-0083), in `dsh-home/android`. The engine writes the
 * book, the app only its control file ([EngineBook]).
 */
class LessonStore(
    dir: File,
    now: () -> Long = System::currentTimeMillis,
) {
    @Serializable
    private data class Way(val tool: String = "", val with: List<String> = emptyList())

    @Serializable
    private data class Entry(
        val id: String,
        val kind: LessonKind,
        val tool: String,
        val where: String = "",
        val error: String = "",
        val way: Way = Way(),
        val say: String = "",
        val count: Int = 1,
        val lastAt: Long,
        val wins: Int = 0,
    )

    private val book = EngineBook(dir, "lessons", now)

    /** Whether new failures are learned from and lessons are told to the agent. */
    val enabled: Boolean get() = book.enabled

    /** Newest first, without what the user deleted. */
    fun all(): List<Lesson> = book.all(Entry::id, Entry::lastAt) { EngineBook.json.decodeFromJsonElement<Entry>(it) }.map(::lessonOf)

    fun setEnabled(on: Boolean) = book.setEnabled(on)

    /** Deletes one lesson; the engine does not learn the same one again. */
    fun forget(id: String) = book.forget(id)

    /** Deletes every lesson kept so far; returns how many there were. */
    fun clear(): Int {
        val gone = all().size
        book.clear()
        return gone
    }

    private fun lessonOf(entry: Entry) =
        Lesson(
            id = entry.id,
            wins = entry.wins,
            kind = entry.kind,
            tool = entry.tool.removePrefix(PHONE_PREFIX),
            where = entry.where,
            error = entry.error,
            worked = entry.way.tool.removePrefix(PHONE_PREFIX),
            workedWith = entry.way.with,
            say = entry.say,
            count = entry.count,
            lastAt = entry.lastAt,
        )

    companion object {
        const val MAX_FORGOTTEN = EngineBook.MAX_FORGOTTEN
        private const val PHONE_PREFIX = "mcp__phone__"
    }
}
