package dev.clavent.engine

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** What the chat sees of the engine. */
interface DshEngine {
    /** The client that carries the chats now; makes one after a stop. */
    suspend fun client(): DshClient

    /** Ends every chat's turn; [EngineUpdate.Closed] says it was intentional. */
    fun stop()

    /** The client in use, or null when none is. */
    val current: DshClient?

    /** Ends one chat's turn; the others go on. */
    fun stopChat(sessionId: String?) = stop()

    /** Hot: every client's session events, then [EngineUpdate.Closed] when it ends. */
    val updates: SharedFlow<EngineUpdate>
}

/** [DshEngine.client] was aborted by [DshEngine.stop]. Not a CancellationException: the caller must end its turn itself. */
class EngineStoppedException : IllegalStateException("engine stopped while starting")

sealed interface EngineUpdate {
    /** The client the update came from. */
    val client: DshClient

    data class Event(override val client: DshClient, val sessionId: String, val event: JsonObject) : EngineUpdate

    /** [intentional]: stopped by [DshEngine.stop], not lost. */
    data class Closed(override val client: DshClient, val intentional: Boolean = false) : EngineUpdate
}

/** Merges each client's [DshClient.updates] into one hot flow, in order per client. */
class EngineRelay(private val scope: CoroutineScope) {
    private val flow = MutableSharedFlow<EngineUpdate>(extraBufferCapacity = 4096)
    val updates: SharedFlow<EngineUpdate> = flow.asSharedFlow()

    /** Collectors of [updates] right now. */
    val subscribers: StateFlow<Int> get() = flow.subscriptionCount

    fun attach(
        client: DshClient,
        intentional: () -> Boolean = { false },
    ) {
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            client.updates.collect { u ->
                when (u) {
                    is DshUpdate.Event -> flow.emit(EngineUpdate.Event(client, u.sessionId, u.event))
                    DshUpdate.Closed -> flow.emit(EngineUpdate.Closed(client, intentional()))
                }
            }
        }
    }
}

/** The chats on Clavent's brain ([host]). Nothing has to be started: the brain lives in the app. */
class BrainEngine(
    scope: CoroutineScope,
    private val host: ChatHost,
) : DshEngine {
    private val relay = EngineRelay(scope)
    private var live: DshClient? = null

    override val updates: SharedFlow<EngineUpdate> = relay.updates

    override val current: DshClient? @Synchronized get() = live

    override suspend fun client(): DshClient = now()

    @Synchronized
    private fun now(): DshClient =
        live ?: DshClient(host).also {
            relay.attach(it, intentional = { true })
            live = it
        }

    override fun stopChat(sessionId: String?) {
        sessionId?.let(host::stop)
    }

    @Synchronized
    override fun stop() {
        host.stopAll()
        live?.close()
        live = null
    }
}
