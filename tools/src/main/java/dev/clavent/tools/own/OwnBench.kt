package dev.clavent.tools.own

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/** One night's best draft for a job: how its trials went and what stopped the first one that failed. */
@Serializable
data class OwnNight(
    val at: Long,
    val tries: List<OwnTry> = emptyList(),
    val why: String = "",
    /** Every trial passed, but the check also accepted the results of other jobs. */
    val blind: Boolean = false,
)

/** The tool being written for one job of the gap book. */
@Serializable
data class OwnAttempt(
    val need: String,
    val nights: List<OwnNight> = emptyList(),
    val best: OwnDraft? = null,
    /** The tool that came out of it, or that already did the job. */
    val tool: String = "",
    /** Why the writer said it cannot be done. */
    val closed: String = "",
) {
    val gaveUp: Boolean get() = tool.isEmpty() && (closed.isNotEmpty() || nights.size >= MAX_NIGHTS)

    companion object {
        const val MAX_NIGHTS = 3
    }
}

/** One time the writer was at work. */
@Serializable
data class OwnWork(
    val at: Long,
    val ms: Long,
    val offered: Boolean = false,
    /** The user asked for it; it counts for neither the night nor the week. */
    val byUser: Boolean = false,
)

@Serializable
data class OwnBenchState(
    val attempts: List<OwnAttempt> = emptyList(),
    val work: List<OwnWork> = emptyList(),
)

private const val KEEP_WORK = 60

/** What the night's writer has tried ([file] under `files/own-tools`, closed to the engine's file and shell tools). */
class OwnBenchStore(private val file: File) {
    private val _state = MutableStateFlow(OwnBenchState())
    private var read = false

    /** The latest state for screens; [now] fills it on first use. */
    val state: StateFlow<OwnBenchState> get() = _state

    @Synchronized
    fun now(): OwnBenchState {
        if (!read) {
            _state.value = runCatching { OwnTool.json.decodeFromString<OwnBenchState>(file.readText()) }.getOrDefault(OwnBenchState())
            read = true
        }
        return _state.value
    }

    @Synchronized
    fun change(edit: (OwnBenchState) -> OwnBenchState) {
        val before = now()
        val next = edit(before).let { it.copy(work = it.work.takeLast(KEEP_WORK)) }
        if (next == before) return
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(OwnTool.json.encodeToString(next))
        Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        _state.value = next
    }

    fun put(attempt: OwnAttempt) = change { s -> s.copy(attempts = s.attempts.filter { it.need != attempt.need } + attempt) }
}
