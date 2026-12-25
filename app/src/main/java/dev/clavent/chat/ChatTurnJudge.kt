package dev.clavent.chat

import dev.clavent.R
import dev.clavent.decision.DecisionHub
import dev.clavent.decision.TurnDecision
import dev.clavent.diag.DiagLog
import dev.clavent.engine.DshRoute
import dev.clavent.navpaths.NavPath
import dev.clavent.navpaths.NavPaths
import dev.clavent.navpaths.StopReason
import dev.clavent.navpaths.handoverPrefix
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the decision model judges: the caller's text, the previous reply and the mid-task flag. */
internal data class JudgeInput(
    val text: String,
    val previousReply: String?,
    val midTask: Boolean,
)

/**
 * The decision model judging one chat's turns (ADR-0037/D4, extracted from ChatRun):
 * a message sent while the previous one is judged waits its turn, a judged route is replayed
 * before the message goes out, and the chat-only hold is applied by the run. The host supplies
 * the decision hub, the saved routes, the run and the sends.
 */
internal class ChatTurnJudge(
    private val scope: CoroutineScope,
    private val sink: Sink,
) {
    /** What the chat supplies around the judging: hub, routes, run and the actual sends. */
    interface Sink {
        /** The decision model (ADR-0037), or null where it is not wired. */
        fun decisions(): DecisionHub?

        /** Saved routes (İş 4b), or null where they are not wired. */
        fun navPaths(): NavPaths?

        /** This chat on the dsh engine, made on first use. */
        fun dshRun(): ChatDshRun

        /** Runs [block] (a send), ending the turn instead of stranding it busy on a failure. */
        fun trySend(block: () -> Unit)

        /** Sends one judged message on [run] (chat-only mode on request). */
        fun sendToRun(
            run: ChatDshRun,
            message: String,
            images: List<Pair<String, String>>,
            chatOnly: Boolean,
            route: DshRoute?,
        )

        /** Shows [text] as a plain notice in the chat (a replayed route's note). */
        fun notice(text: String)

        /** A localized line (string resource [res] with [args]). */
        fun text(
            res: Int,
            vararg args: Any,
        ): String

        /** A localized plural line (string resource [res] for [count]). */
        fun quantityText(
            res: Int,
            count: Int,
        ): String
    }

    private val pending = PendingJudgements(scope)

    fun isJudging(): Boolean = pending.active()

    fun cancelJudge() = pending.cancel()

    /** One dsh message (turn or steer); preset is workspace-write, tool calls go through DshApprovals. */
    fun send(
        message: String,
        images: List<Pair<String, String>>,
        input: JudgeInput,
        /** The turn's route (D.13); null for a steer, which keeps the running turn's route. */
        route: DshRoute? = null,
    ) {
        val hub = sink.decisions()
        if (hub == null) {
            sink.trySend { sink.dshRun().send(message, images, route = route) }
            return
        }
        // One message at a time: a message sent while the previous is judged must not start a second turn.
        pending.enqueue {
            val run = sink.dshRun()
            if (run.busy) {
                sink.sendToRun(run, message, images, false, null)
            } else {
                hub.request = input.text
                val d = judgeTurn(hub, input)
                currentCoroutineContext().ensureActive()
                val prefix = d.route?.let { replayRoute(it) }.orEmpty()
                currentCoroutineContext().ensureActive()
                sink.sendToRun(run, prefix + message, images, d.chatOnly, route)
            }
        }
    }

    /** The decision model, guarded: a failure here sends unjudged instead of stranding the turn busy. */
    private suspend fun judgeTurn(
        hub: DecisionHub,
        input: JudgeInput,
    ): TurnDecision {
        val outcome =
            runCatching {
                sink.navPaths()?.beginTurn(input.text)
                hub.beforeTurn(input.text, input.previousReply, sink.navPaths()?.candidates(input.text).orEmpty(), input.midTask)
            }
        val failure = outcome.exceptionOrNull()
        if (failure is CancellationException) throw failure
        if (failure != null) DiagLog.error(TAG, "decision failed; sending without it", failure)
        return outcome.getOrNull() ?: TurnDecision(false, null)
    }

    /** Replays [route] and returns the note for the main model ("" when nothing was done); shows the user a notice. */
    private suspend fun replayRoute(route: NavPath): String {
        val nav = sink.navPaths()
        val o =
            nav?.let {
                runCatching { it.replay(route) }.onFailure { error ->
                    if (error is CancellationException) throw error
                }.getOrNull()
            }
        currentCoroutineContext().ensureActive()
        if (nav == null || o == null || o.done == 0) return ""
        val app = nav.appName(route.pkg)
        val what = (listOf(app) + o.labels).joinToString(" › ")
        val res = if (o.stop == StopReason.END) R.string.nav_replayed else R.string.nav_replayed_partial
        sink.notice(sink.text(res, what, sink.quantityText(R.plurals.steps, o.done)))
        return handoverPrefix(o, app).orEmpty()
    }

    private companion object {
        const val TAG = "chat"
    }
}

/** One queue per chat. Cancel waiters before the active job releases the send mutex. */
internal class PendingJudgements(private val scope: CoroutineScope) {
    private val sends = Mutex()
    private val jobs = linkedSetOf<Job>()

    fun active(): Boolean = synchronized(jobs) { jobs.isNotEmpty() }

    fun enqueue(block: suspend () -> Unit) {
        val job =
            scope.launch(start = CoroutineStart.LAZY) {
                sends.withLock {
                    currentCoroutineContext().ensureActive()
                    block()
                }
            }
        synchronized(jobs) { jobs.add(job) }
        job.invokeOnCompletion { synchronized(jobs) { jobs.remove(job) } }
        job.start()
    }

    fun cancel() {
        val pending = synchronized(jobs) { jobs.toList().asReversed().also { jobs.clear() } }
        pending.forEach { it.cancel() }
    }
}
