package dev.clavent.chat

import dev.clavent.R
import dev.clavent.diag.DiagLog
import dev.clavent.engine.DshEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The engine jobs of one chat (E13, extracted from ChatSession): a job's output, stopping one of
 * the chat's jobs, and the job-list reconciliation when a chat reopens or a stop fails. The host
 * supplies the session id, the engine, the items, the keys and the notices.
 */
internal class ChatJobs(
    private val scope: CoroutineScope,
    private val sink: Sink,
) {
    /** What the chat holds and shows around its jobs. */
    interface Sink {
        /** The chat's engine session id, or null before its first event. */
        fun sessionId(): String?

        /** The embedded dsh engine, or null where it is not wired. */
        fun engine(): DshEngine?

        /** A localized line (string resource [res]) for a notice. */
        fun text(res: Int): String

        /** Shows [text] as a notice in the chat. */
        fun notice(
            text: String,
            isError: Boolean,
        )

        /** Replaces the chat's items with [transform] applied to them. */
        fun updateItems(transform: (List<ChatItem>) -> List<ChatItem>)

        /** A fresh item key. */
        fun nextKey(): String
    }

    /** E13: what one of the chat's jobs printed last; null when the engine cannot say. */
    suspend fun jobOutput(jobId: String): JobRpc.Output? {
        val id = sink.sessionId()
        val engine = sink.engine()
        if (id == null || engine == null) return null
        val outcome = runCatching { engine.client().jobOutput(id, jobId) }
        val failure = outcome.exceptionOrNull()
        if (failure is CancellationException) throw failure
        if (failure != null) DiagLog.error(TAG, "job output failed", failure)
        return outcome.getOrNull()
    }

    /** E13: the user stops one of the chat's jobs; its card turns "stopped" from the engine's own event. */
    fun killJob(jobId: String) {
        val id = sink.sessionId() ?: return
        val engine = sink.engine() ?: return
        scope.launch {
            val outcome = runCatching { engine.client().jobKill(id, jobId) }
            val failure = outcome.exceptionOrNull()
            if (failure is CancellationException) throw failure
            if (failure != null) {
                DiagLog.error(TAG, "job stop failed", failure)
                sink.notice(sink.text(R.string.job_stop_failed), isError = true)
                onJobStopFailed(jobId)
            }
        }
    }

    /** The user's full stop: ends [jobIds], waiting at most [STOP_MS] for the engine to say so. */
    suspend fun killAll(jobIds: List<String>) {
        val id = sink.sessionId() ?: return
        val engine = sink.engine() ?: return
        withTimeoutOrNull(STOP_MS) {
            jobIds.forEach { jobId ->
                val failure = runCatching { engine.client().jobKill(id, jobId) }.exceptionOrNull()
                if (failure is CancellationException) throw failure
                if (failure != null) DiagLog.error(TAG, "job stop failed", failure)
            }
        }
    }

    /** E13: a reopened chat asks the engine which of its jobs still run. */
    fun refreshJobs() {
        val id = sink.sessionId() ?: return
        val engine = sink.engine() ?: return
        scope.launch {
            val listed = fetchListed(id, engine)
            if (listed != null) {
                sink.updateItems { reconcileJobs(it, listed) { sink.nextKey() } }
            }
        }
    }

    /** The user's stop failed: the card follows the engine's job list, so a job it no longer has stops counting. */
    fun onJobStopFailed(jobId: String) {
        scope.launch {
            val id = sink.sessionId()
            val engine = sink.engine()
            val listed = if (id == null || engine == null) null else fetchListed(id, engine)
            sink.updateItems { jobStopFailed(it, jobId, listed) { sink.nextKey() } }
        }
    }

    /** The engine's job list for [id], or null (logged) when it could not be read. */
    private suspend fun fetchListed(
        id: String,
        engine: DshEngine,
    ): List<JobInfo>? {
        val outcome = runCatching { engine.client().jobList(id) }
        val failure = outcome.exceptionOrNull()
        if (failure is CancellationException) throw failure
        if (failure != null) DiagLog.error(TAG, "job list failed", failure)
        return outcome.getOrNull()
    }

    private companion object {
        const val TAG = "chat"
        const val STOP_MS = 2_000L
    }
}
