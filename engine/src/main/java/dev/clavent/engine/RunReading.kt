package dev.clavent.engine

import dev.clavent.chat.StreamEvent
import dev.clavent.mcp.ToolEvidence
import dev.clavent.trace.TracePace
import dev.clavent.trace.TraceRecorder
import dev.clavent.trace.TraceStep

/** How a run ended. [closed]: its engine went away before it said anything about an end. */
internal class RunEnd(
    val ok: Boolean,
    val error: String?,
    val closed: Boolean = false,
    val warning: String? = null,
) {
    /** What the user reads as the result, [last] being the agent's own last words. */
    fun text(
        last: String?,
        texts: TaskTexts,
    ): String =
        when {
            warning != null -> warning
            ok -> last ?: texts.noAnswer()
            closed -> listOfNotNull(last, texts.engineClosed()).joinToString("\n")
            else -> listOfNotNull(last, error).joinToString("\n").ifEmpty { texts.noAnswer() }
        }
}

/**
 * Reads one run's events in order, whichever engine they come from: the last words, the trace, and whether what the agent
 * says it did is borne out by its tools' results. A call alone proves no side effect.
 */
internal class RunReading(
    private val trace: TraceRecorder?,
    private val traceId: String?,
    private val texts: TaskTexts,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val open = mutableMapOf<String, String>()
    private val started = mutableMapOf<String, Long>()
    private val evidence = ToolEvidence()
    private var notificationFailed = false

    @Volatile var lastText: String? = null
        private set

    @Volatile var notified = false
        private set

    @Volatile var traceFinished = false
        private set

    /** The end, once [e] is the last event. */
    fun take(e: StreamEvent): RunEnd? {
        when (e) {
            is StreamEvent.Text -> lastText = e.text
            is StreamEvent.ToolUse -> {
                open[e.id] = e.name
                started[e.id] = now()
                step(TraceStep(now(), "tool_start", e.name, e.summary))
            }
            is StreamEvent.ToolResult -> result(e)
            is StreamEvent.Pace -> traceId?.let { trace?.pace(it, TracePace(e.steps, e.again, e.tool, e.times)) }
            is StreamEvent.Done -> return done(e)
            else -> Unit
        }
        return null
    }

    private fun result(e: StreamEvent.ToolResult) {
        val name = open.remove(e.toolUseId).orEmpty()
        if (!notifies(name)) {
            evidence.record(name, e.text, e.isError)
        } else if (!e.isError && e.text.trimEnd().substringAfterLast('\n') == "effect: CHANGED") {
            notified = true
        } else {
            notificationFailed = true
        }
        step(TraceStep(now(), "tool_result", null, e.text, started.remove(e.toolUseId)?.let { now() - it }, e.isError))
    }

    private fun done(e: StreamEvent.Done): RunEnd {
        val warning =
            when {
                evidence.needsCheck -> texts.needsCheck(evidence.selfCheck?.unconfirmed)
                (notificationFailed || open.values.any(::notifies)) && !notified -> texts.notificationFailed()
                open.isNotEmpty() -> texts.needsCheck()
                else -> null
            }
        val ok = !e.isError && warning == null
        traceFinished = true
        traceId?.let { trace?.finish(it, e.tokens, e.costUsd, !ok) }
        return RunEnd(ok, e.text, warning = warning)
    }

    private fun step(s: TraceStep) {
        traceId?.let { trace?.step(it, s) }
    }

    private fun notifies(name: String) = name.substringAfterLast("__") == "notify_user"
}
