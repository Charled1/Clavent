package dev.clavent.live

import dev.clavent.mcp.Effect
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * The phone work of a session: one pair of hands, so one call at a time, in order. Used only from the session's own
 * coroutine; [post] brings a call's news back to it.
 */
@Suppress("TooManyFunctions") // One queue; splitting it would spread the "one call at a time" rule.
internal class LiveWork(
    private val scope: CoroutineScope,
    private val hands: LiveHands,
    private val setup: LiveSetup,
    private val now: () -> Long,
    private val post: (() -> Unit) -> Unit,
) {
    class Running(val call: LiveCall, val startedAt: Long) {
        var job: Job? = null
        var label = ""
        var title = ""
        var needsYou = false
        var progressAt = startedAt

        /** The service no longer waits for this one: its result goes out as a note. */
        var withdrawn = false
    }

    /** A result, and whether the service still waits for it. */
    var onResult: (LiveCommand.Result, Boolean) -> Unit = { _, _ -> }
    var onCard: (Running) -> Unit = {}
    var onLine: (Running, String) -> Unit = { _, _ -> }

    var running: Running? = null
        private set
    val waiting = ArrayDeque<LiveCall>()
    val done = mutableListOf<LiveDone>()

    /** Ids already taken, with their result once there is one: a call that arrives twice runs once. */
    private val seen = LinkedHashMap<String, LiveCommand.Result?>()
    private var asked = 0

    val idle get() = running == null && waiting.isEmpty()

    /** The user asked for something new: the count of calls starts again. */
    fun newRequest() {
        asked = 0
    }

    /** Takes [call], or answers it at once when [refusal] or a limit says no. The caller then calls [next]. */
    fun take(
        call: LiveCall,
        refusal: String?,
    ) {
        if (call.id in seen) {
            seen[call.id]?.let { onResult(it, true) }
            return
        }
        when {
            refusal != null -> refuse(call, refusal, Effect.NEEDS_USER)
            setup.tools.none { it.name == call.tool } -> refuse(call, LiveText.NOT_OFFERED, Effect.FAILED)
            asked >= setup.limits.callsPerRequest -> refuse(call, LiveText.TOO_MANY, Effect.NEEDS_USER)
            running != null && waiting.size >= setup.limits.maxWaiting -> refuse(call, LiveText.BUSY, Effect.FAILED)
            else -> {
                asked++
                remember(call.id, null)
                waiting += call
            }
        }
    }

    fun next() {
        if (running != null) return
        val call = waiting.removeFirstOrNull() ?: return
        val work = Running(call, now())
        running = work
        work.job = scope.launch { run(work) }
    }

    /** The service took a call back. A running one is finished: half a change is worse than an unwanted one. */
    fun withdraw(id: String) {
        waiting.removeAll { it.id == id }
        running?.takeIf { it.call.id == id }?.withdrawn = true
    }

    /** Drops what waits and cuts what runs. The cut call still reports, as unknown, when it has really stopped. */
    fun cut(why: String) {
        val dropped = waiting.toList()
        waiting.clear()
        dropped.forEach { refuse(it, why, Effect.NEEDS_USER) }
        running?.job?.cancel()
    }

    /** The service forgot the conversation: its call ids mean nothing any more. */
    fun forget() {
        seen.clear()
        waiting.clear()
        running?.let {
            it.withdrawn = true
            remember(it.call.id, null)
        }
    }

    private suspend fun run(work: Running) {
        val outcome =
            try {
                hands.run(work.call) { step -> post { if (running === work) stepped(work, step) } }
            } catch (e: CancellationException) {
                post { settle(work, LiveOutcome(LiveText.CUT, Effect.UNKNOWN)) }
                throw e
            } catch (
                @Suppress("TooGenericExceptionCaught", "SwallowedException") e: Exception,
            ) {
                // The message may quote the screen, so only the fact goes on.
                LiveOutcome(LiveText.FAILED, Effect.UNKNOWN)
            }
        post { settle(work, outcome) }
    }

    private fun stepped(
        work: Running,
        step: LiveStep,
    ) {
        when (step) {
            is LiveStep.Doing -> work.label = step.label
            is LiveStep.About -> work.title = step.title
            is LiveStep.Line -> onLine(work, step.text)
            LiveStep.Answered -> work.needsYou = false
            LiveStep.NeedsYou ->
                if (!work.needsYou) {
                    work.needsYou = true
                    onCard(work)
                }
        }
    }

    private fun settle(
        work: Running,
        outcome: LiveOutcome,
    ) {
        if (running !== work) return
        running = null
        done += LiveDone(work.call.tool, work.title.ifBlank { work.label }, outcome.effect)
        val text = LiveText.result(outcome.text, outcome.effect, setup.limits.resultChars)
        val result = LiveCommand.Result(work.call.id, text, outcome.effect)
        remember(work.call.id, result)
        onResult(result, !work.withdrawn)
    }

    private fun refuse(
        call: LiveCall,
        why: String,
        effect: Effect,
    ) {
        val result = LiveCommand.Result(call.id, LiveText.result(why, effect, setup.limits.resultChars), effect)
        remember(call.id, result)
        onResult(result, true)
    }

    private fun remember(
        id: String,
        result: LiveCommand.Result?,
    ) {
        seen[id] = result
        while (seen.size > MAX_SEEN) seen.remove(seen.keys.first())
    }

    private companion object {
        const val MAX_SEEN = 256
    }
}
