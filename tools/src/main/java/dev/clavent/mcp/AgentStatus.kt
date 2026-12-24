package dev.clavent.mcp

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.json.JsonObject

/** The step under way as a sentence; [broad]: it only says that something goes on, so a more exact one is worth waiting for. */
data class Doing(
    val label: String,
    val broad: Boolean = false,
)

/**
 * What Clavent is doing on the phone right now, for the bubble's status line and the screen-edge glow
 * (shown while screen tools run, like Dsh-Android's "screen edge lights up").
 */
object AgentStatus {
    private val _doing = MutableStateFlow<Doing?>(null)
    val doing: StateFlow<Doing?> = _doing

    private val _status = MutableStateFlow<String?>(null)
    val status: StateFlow<String?> = _status

    private val _screenActive = MutableStateFlow(false)
    val screenActive: StateFlow<Boolean> = _screenActive

    private class Running(val id: Long, val doing: Doing)

    private val steps = ArrayDeque<Running>()
    private var lastId = 0L

    /** Resolves string resources and app names; set once at app start (D1). Unset (unit tests), labels come out empty. */
    @Volatile private var strings: (Int, Array<out Any>) -> String = { _, _ -> "" }

    @Volatile private var apps: (String) -> String? = { null }

    fun init(
        appLabel: (String) -> String? = { null },
        resolve: (Int, Array<out Any>) -> String,
    ) {
        apps = appLabel
        strings = resolve
    }

    /** The step [tool] begins; the returned id ends this step and no other. */
    fun begin(
        tool: PhoneTool,
        args: JsonObject,
    ): Long {
        // An app's name may take a moment to look up: outside the lock.
        val saying = StepWords.of(tool.name, args, apps)
        return start(Doing(StepWords.say(saying, strings), saying.word.broad), onScreen = tool.group == "screen" || tool.name == "app_open")
    }

    @Synchronized
    private fun start(
        doing: Doing,
        onScreen: Boolean,
    ): Long {
        val id = ++lastId
        steps.addLast(Running(id, doing))
        show()
        if (onScreen) _screenActive.value = true
        return id
    }

    /** Calls overlap and end in any order: only the step with this [id] goes, so no ended step stays on show. */
    @Synchronized
    fun end(id: Long) {
        steps.removeAll { it.id == id }
        show()
        if (steps.isEmpty()) _screenActive.value = false
    }

    private fun show() {
        val now = steps.lastOrNull()?.doing
        _doing.value = now
        _status.value = now?.label
    }

    /** A tool call as a sentence: what it does now, or [done] what it did. */
    fun label(
        name: String,
        args: JsonObject,
        done: Boolean = false,
    ): String = StepWords.say(StepWords.of(name, args, apps), strings, done)

    /** [label] of a step the agent takes outside the phone's tools (web, files). */
    fun doing(
        name: String,
        args: JsonObject,
    ): Doing = StepWords.of(name, args, apps).let { Doing(StepWords.say(it, strings), it.word.broad) }
}
