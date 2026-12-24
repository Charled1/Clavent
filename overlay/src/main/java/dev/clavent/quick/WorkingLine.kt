package dev.clavent.quick

import dev.clavent.overlay.R
import dev.clavent.chat.StreamEvent

/** What the "Clavent is working" notification says (spec 2026-11-28-working-island-design §1). */
data class WorkingLine(
    val kind: Kind,
    /** The running tool's label (AgentStatus); only for [Kind.STATUS]. May carry screen text: never on the lock screen. */
    val status: String?,
    /** (step under way, total), as on the bubble pill. */
    val step: Pair<Int, Int>?,
) {
    enum class Kind { PAUSED, WAITING, STATUS, THINKING }
}

/** Null while Clavent is idle (the notification goes away). */
fun workingLine(
    busy: Boolean,
    status: String?,
    steps: StreamEvent.Steps?,
    waiting: Boolean,
    /** The user paused Clavent (D.14): shown even when no chat turn runs (a task may be held). */
    paused: Boolean = false,
): WorkingLine? {
    if (!busy && status == null && !waiting && !paused) return null
    val kind =
        when {
            paused -> WorkingLine.Kind.PAUSED
            waiting -> WorkingLine.Kind.WAITING
            status != null -> WorkingLine.Kind.STATUS
            else -> WorkingLine.Kind.THINKING
        }
    return WorkingLine(kind, status.takeIf { kind == WorkingLine.Kind.STATUS }, stepCounter(steps))
}

/** "2/5 · Ekranı okuyor…"; [res] resolves a string id with its arguments (Context.getString). */
fun workingText(
    line: WorkingLine,
    res: (Int, List<Any>) -> String,
): String {
    val base =
        when (line.kind) {
            WorkingLine.Kind.PAUSED -> res(R.string.working_paused, emptyList())
            WorkingLine.Kind.WAITING -> res(R.string.working_waiting, emptyList())
            WorkingLine.Kind.STATUS -> res(R.string.bubble_status, listOf(line.status.orEmpty()))
            WorkingLine.Kind.THINKING -> res(R.string.bubble_thinking, emptyList())
        }
    return line.step?.let { (n, total) -> res(R.string.bubble_step, listOf(n, total, base)) } ?: base
}

/** The status bar chip (Android 16 live update): the count only, so no screen text reaches it. */
fun workingChip(line: WorkingLine): String? = line.step?.let { (n, total) -> "$n/$total" }

/** The pill's "n/total" (spec 2026-11-28-bubble-steps-design §3): the step under way; none without a list of two or more. Extracted from BubbleLogic.kt (G2/A1). */
fun stepCounter(steps: StreamEvent.Steps?): Pair<Int, Int>? =
    steps?.takeIf { it.total >= 2 }?.let { minOf(it.done + 1, it.total) to it.total }
