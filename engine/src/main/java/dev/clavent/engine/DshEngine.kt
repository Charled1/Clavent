package dev.clavent.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** What the chat sees of the engine across its generations (one Node per `:engine` process, restarted on stop). */
interface DshEngine {
    /**
     * An initialized client of the running engine; starts (or restarts) the engine when none runs. Throws
     * [EngineStoppedException] when a [stop] aborts that start, and [EngineCrashLoopException] when the
     * crash-loop guard refuses a restart (P0-08).
     */
    suspend fun client(): DshClient

    /**
     * Stops the engine, or aborts a start still in progress. dsh has no per-session cancel (its SDK server has no
     * such method): this ends every run on it, and their [EngineUpdate.Closed] says it was intentional.
     */
    fun stop()

    /** The client of the generation running now, or null. */
    val current: DshClient?

    val alive: StateFlow<Boolean>

    /** Hot: every generation's session events, then [EngineUpdate.Closed] when that generation's channel ends. */
    val updates: SharedFlow<EngineUpdate>
}

/**
 * [DshEngine.client] was aborted by [DshEngine.stop] (some chat stopped the engine while it was starting). Not a
 * CancellationException: the caller was not cancelled, so it must end its turn itself.
 */
class EngineStoppedException : IllegalStateException("engine stopped while starting")

/**
 * [DshEngine.client] refused to (re)start the engine: it crashed repeatedly inside the crash-loop
 * window (P0-08). The caller shows the blocked state; repair or a one-shot retry lifts it.
 */
class EngineCrashLoopException : IllegalStateException("engine crash loop: not restarting")

sealed interface EngineUpdate {
    /** The generation the update came from. */
    val client: DshClient

    data class Event(override val client: DshClient, val sessionId: String, val event: JsonObject) : EngineUpdate

    /** [intentional]: stopped by [DshEngine.stop] (a user stop in some chat, or the idle shutdown), not a crash. */
    data class Closed(override val client: DshClient, val intentional: Boolean = false) : EngineUpdate
}

/** Merges each generation's [DshClient.updates] into one hot flow, in wire order per generation. */
class EngineRelay(private val scope: CoroutineScope) {
    private val flow = MutableSharedFlow<EngineUpdate>(extraBufferCapacity = 4096)
    val updates: SharedFlow<EngineUpdate> = flow.asSharedFlow()

    /** Collectors of [updates] right now. */
    val subscribers: StateFlow<Int> get() = flow.subscriptionCount

    /**
     * Subscribes to [client] before returning: its events have no replay, so this must run before the first request
     * (initialize included). [intentional] is read when the channel ends; [onClosed] runs after the
     * [EngineUpdate.Closed] item was relayed.
     */
    fun attach(
        client: DshClient,
        intentional: () -> Boolean = { false },
        onClosed: () -> Unit = {},
    ) {
        // UNDISPATCHED: the collector registers on the peer's SharedFlow synchronously, before attach returns.
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            client.updates.collect { u ->
                when (u) {
                    is DshUpdate.Event -> flow.emit(EngineUpdate.Event(client, u.sessionId, u.event))
                    DshUpdate.Closed -> {
                        flow.emit(EngineUpdate.Closed(client, intentional()))
                        onClosed()
                    }
                }
            }
        }
    }
}
