package dev.clavent.mcp

import dev.clavent.policy.TaskCalls
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.CoroutineContext

/**
 * Heavy resources a turn opened and must not outlive it (the controlled browser above all: a WebView left
 * on a background screen keeps its timers and scripts running and heats the phone).
 *
 * Tools register what they opened under the turn that owns the call; a turn registers the same resource
 * name twice (several browser_open calls) and only the latest action is kept. Releasing a turn runs each
 * of its actions once — except a resource other turns still retain: the shared browser is closed only
 * when its last turn ends, never under a chat that is still driving it. Release is idempotent, and a
 * throwing action never stops the others or the turn that is ending. Long-lived features the user enabled
 * (keepalive, the engine, phone-mcp itself) are never registered here.
 */
class TurnResources {
    /** turn key -> resource name -> release action. */
    private val byTurn = ConcurrentHashMap<String, ConcurrentHashMap<String, () -> Unit>>()

    /** [turnKey] takes ownership of [resource]; its [release] runs when that turn ends (see class doc). */
    fun register(
        turnKey: String,
        resource: String,
        release: () -> Unit,
    ) {
        byTurn.computeIfAbsent(turnKey) { ConcurrentHashMap() }[resource] = release
    }

    /** Ends [turnKey]: runs its releases once, skipping resources another live turn still retains. */
    fun releaseTurn(turnKey: String) {
        val mine = byTurn.remove(turnKey) ?: return
        mine.forEach { (resource, release) ->
            if (retainedBy(resource).isEmpty()) {
                runCatching { release() }
            }
        }
    }

    /** The turns that still retain [resource] (empty when nobody does). */
    fun retainedBy(resource: String): Set<String> {
        return byTurn.entries.filter { it.value.containsKey(resource) }.map { it.key }.toSet()
    }

    companion object {
        /** The app's one registry: chat turns (ChatSession) and task tools write into the same map. */
        val shared = TurnResources()

        /**
         * The key of the turn owning a call running in [context]: a task run's id, else the chat turn a
         * phone-mcp call was stamped with ([TaskCalls.ChatTurn]), else the most recently begun chat.
         * The fallbacks keep a tool that runs outside a stamped call releasing under its chat's key.
         */
        fun turnKey(context: CoroutineContext): String =
            context[TaskCalls.Grant]?.taskId
                ?: context[TaskCalls.ChatTurn]?.session
                ?: sharedSession()
                ?: CHAT_TURN

        private fun sharedSession(): String? = ChatTurns.shared.session

        private const val CHAT_TURN = "chat"
    }
}
