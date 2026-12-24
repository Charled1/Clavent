package dev.clavent.goals

import dev.clavent.diag.DiagLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class GoalDoc(
    val goals: List<Goal> = emptyList(),
    /** Work turns, oldest first; the caps are counted from these. */
    val turns: List<Turn> = emptyList(),
) {
    fun goal(id: String): Goal? = goals.firstOrNull { it.id == id }

    /** Something here needs the heartbeat; without a goal, or with only paused and watched ones, nothing does. */
    val alive: Boolean
        get() = turns.any { it.state == TurnState.OPEN } || goals.any { it.state == GoalState.ACTIVE || it.state.open && (it.question != null || it.news) }

    fun with(goal: Goal): GoalDoc = copy(goals = goals.map { if (it.id == goal.id) goal else it })

    companion object {
        const val MAX_TURNS = 400
    }
}

/**
 * `<dir>/goals.sealed` in app storage. The goals name what the user saves for and struggles with, so the app hands in [seal]
 * and [unseal]; without them the text is stored as it is. Nothing is read before [open], which may wait for the key store
 * and so belongs off the main thread.
 */
class GoalStore(
    private val dir: File,
    private val seal: (String) -> String = { it },
    private val unseal: (String) -> String = { it },
) {
    private val file = File(dir, FILE)
    private val json = Json { ignoreUnknownKeys = true }
    private val _state = MutableStateFlow(GoalDoc())
    private var opened = false
    val state: StateFlow<GoalDoc> = _state

    @Synchronized
    fun open(): GoalDoc {
        if (!opened) {
            _state.value = load()
            opened = true
        }
        return _state.value
    }

    /** Written before anyone sees it: a turn that was counted stays counted when the process dies. */
    @Synchronized
    fun update(change: (GoalDoc) -> GoalDoc): GoalDoc {
        val old = open()
        val next = change(old)
        if (next == old) return next
        dir.mkdirs()
        val tmp = File(dir, "$FILE.tmp")
        tmp.writeText(seal(json.encodeToString(GoalDoc.serializer(), next)))
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "goals not saved" }
        }
        _state.value = next
        return next
    }

    /** What a backup carries: the sentence, the plan and which record is meant. No number, no log, no answer. */
    fun export(to: File) {
        val doc = open()
        if (doc.goals.isEmpty()) return
        to.parentFile?.mkdirs()
        val bare = doc.goals.map { it.copy(log = emptyList(), said = emptyList(), counted = emptyList(), question = null, reply = null, wish = null) }
        to.writeText(json.encodeToString(GoalDoc.serializer(), GoalDoc(goals = bare)))
    }

    /** Goals that came in with a backup wait, paused, until the user lets each go on; the readable copy is removed. */
    private fun restored(): GoalDoc? {
        val from = File(dir, EXPORT).takeIf { it.isFile } ?: return null
        val doc = runCatching { json.decodeFromString(GoalDoc.serializer(), from.readText()) }.getOrNull()
        val goals = doc?.goals?.map { if (it.state == GoalState.ACTIVE || it.state == GoalState.QUEUED) it.copy(state = GoalState.PAUSED) else it }
        goals?.let { file.writeText(seal(json.encodeToString(GoalDoc.serializer(), GoalDoc(goals = it)))) }
        from.delete()
        return goals?.let { GoalDoc(goals = it) }
    }

    private fun load(): GoalDoc {
        restored()?.let { return it }
        if (!file.isFile) return GoalDoc()
        return runCatching { json.decodeFromString(GoalDoc.serializer(), unseal(file.readText())) }.getOrElse {
            DiagLog.log("goals", "record unreadable, starting empty")
            runCatching { file.copyTo(File(dir, "$FILE.bak"), overwrite = true) }
            GoalDoc()
        }
    }

    companion object {
        private const val FILE = "goals.sealed"

        /** The copy a backup writes and a restore puts back into the same folder. */
        const val EXPORT = "plan.json"
    }
}
