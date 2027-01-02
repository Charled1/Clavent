package dev.clavent.chat

import dev.clavent.trace.TracePace
import dev.clavent.trace.TraceRecorder
import dev.clavent.trace.TraceStep

/**
 * One chat's trace bookkeeping (extracted from ChatRun): the open run's id, the tool
 * start times, the steps written into it and its finishing. The host decides when a turn opens,
 * steps and ends a trace; this holder keeps that state in one place.
 */
internal class TurnTrace(
    private val trace: TraceRecorder?,
    private val engine: String,
) {
    @Volatile private var traceId: String? = null

    /** Tool call id -> start time (ms); guarded by itself. */
    private val toolStarts = HashMap<String, Long>()

    /** Opens a trace titled [title] (truncated) unless one is already open; true when a new one opened. */
    fun open(title: String): Boolean =
        synchronized(this) {
            if (traceId != null) {
                false
            } else {
                traceId = trace?.start(engine, title.take(TITLE_CHARS))
                synchronized(toolStarts) { toolStarts.clear() }
                true
            }
        }

    /** Records one step of the open trace; a no-op when no trace is open. */
    fun step(
        kind: String,
        name: String?,
        detail: String?,
        durationMs: Long? = null,
        isError: Boolean = false,
    ) {
        val id = traceId ?: return
        trace?.step(id, TraceStep(System.currentTimeMillis(), kind, name, detail, durationMs, isError))
    }

    fun pace(e: StreamEvent.Pace) {
        val id = traceId ?: return
        trace?.pace(id, TracePace(e.steps, e.again, e.tool, e.times))
    }

    /** A tool started: stamps its start time and steps "tool_start" into the open trace. */
    fun toolStart(
        id: String,
        name: String,
        summary: String,
    ) {
        synchronized(toolStarts) { toolStarts[id] = System.currentTimeMillis() }
        step("tool_start", name, summary)
    }

    /** A tool result: steps "tool_result" with the duration since [toolStart], when one was stamped. */
    fun toolResult(
        id: String,
        text: String,
        isError: Boolean,
    ) {
        val started = synchronized(toolStarts) { toolStarts.remove(id) }
        step("tool_result", null, text, started?.let { System.currentTimeMillis() - it }, isError)
    }

    /** Finishes the open trace (once); a no-op when none is open. */
    fun finish(
        tokens: Long = 0,
        costUsd: Double? = null,
        isError: Boolean = false,
        stopped: Boolean = false,
    ) {
        synchronized(this) {
            val id = traceId ?: return
            traceId = null
            trace?.finish(id, tokens, costUsd, isError, stopped)
        }
    }

    private companion object {
        const val TITLE_CHARS = 120
    }
}
