package dev.clavent.engine

import dev.clavent.chat.Attachment
import dev.clavent.chat.JobInfo
import dev.clavent.chat.JobRpc
import dev.clavent.chat.SubagentRow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.transformWhile
import kotlinx.serialization.json.JsonObject

/** What a client delivers: the chats' events in order, then [Closed] once when it ends. */
sealed interface DshUpdate {
    data class Event(val sessionId: String, val event: JsonObject) : DshUpdate

    data object Closed : DshUpdate
}

/** The client was closed while it was asked something; its end arrives as [DshUpdate.Closed]. */
class ClientClosedException : IllegalStateException("the client is closed")

/** The chats' door to Clavent's brain. One client carries [host]'s events at a time; a stop of everything ends it. */
class DshClient(private val host: ChatHost) {
    private val line = Channel<DshUpdate>(Channel.UNLIMITED)

    /** The channel ended. */
    @Volatile
    var isClosed = false
        private set

    init {
        host.attach { session, event -> line.trySend(DshUpdate.Event(session, event)) }
    }

    /** One collector; completes after [DshUpdate.Closed]. */
    val updates: Flow<DshUpdate> =
        line.receiveAsFlow().transformWhile { u ->
            emit(u)
            u != DshUpdate.Closed
        }

    fun close() {
        isClosed = true
        line.trySend(DshUpdate.Closed)
    }

    private fun open() {
        if (isClosed) throw ClientClosedException()
    }

    /** Returns the id of the message. */
    suspend fun prompt(
        sessionId: String,
        text: String,
        images: List<Attachment>,
        /** Limits this message to plain talk; null = everything. */
        mode: JsonObject? = null,
        /** The chat's model for this message; null = the one it had. */
        route: DshRoute? = null,
    ): String {
        open()
        host.open(sessionId)
        return host.prompt(sessionId, text, route, images.mapNotNull { it.image }, mode)
    }

    /** Takes back a message that still waits for its turn. */
    fun removeQueued(
        sessionId: String,
        itemId: String,
    ) {
        open()
        host.remove(sessionId, itemId)
    }

    /** The agents that work, or worked, in the running turn. */
    fun subagentList(sessionId: String): List<SubagentRow> = host.helpers(sessionId)

    /** Stops one agent; the main work goes on without it. */
    fun subagentStop(
        sessionId: String,
        agentId: String,
    ) = host.stopHelper(sessionId, agentId)

    /** This chat's commands that go on by themselves. */
    suspend fun jobList(sessionId: String): List<JobInfo> = host.jobs(sessionId)

    suspend fun jobOutput(
        sessionId: String,
        jobId: String,
    ): JobRpc.Output = host.jobOutput(sessionId, jobId)

    suspend fun jobKill(
        sessionId: String,
        jobId: String,
    ) = host.stopJob(sessionId, jobId)

    /**
     * A new session [childSessionId] that knows what was said in [sessionId] before [beforeMessageId].
     * [ForkResult.inherited]: how many events it takes along; [ForkResult.closers]: what the app logs after its copy.
     */
    suspend fun fork(
        sessionId: String,
        childSessionId: String,
        beforeMessageId: String,
    ): ForkResult {
        host.open(sessionId)
        return ForkResult(host.fork(sessionId, childSessionId, beforeMessageId), emptyList())
    }

    data class ForkResult(val inherited: Int, val closers: List<JsonObject>)
}
