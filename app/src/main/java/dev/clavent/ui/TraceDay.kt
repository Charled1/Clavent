package dev.clavent.ui

import dev.clavent.memory.MemoryRecall
import dev.clavent.trace.TraceRun
import dev.clavent.trace.TraceStep
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

internal enum class DidEnd { RUNNING, DONE, HALF, STOPPED }

internal val TraceRun.end: DidEnd
    get() =
        when {
            endedAt == null -> DidEnd.RUNNING
            stopped -> DidEnd.STOPPED
            isError -> DidEnd.HALF
            else -> DidEnd.DONE
        }

internal fun TraceRun.lasted(nowMs: Long): Long = ((endedAt ?: nowMs) - startedAt).coerceAtLeast(0)

/** The same job done several times in a row, newest first. */
internal data class DidRow(val title: String, val runs: List<TraceRun>) {
    val half: Int get() = runs.count { it.end == DidEnd.HALF }
}

internal data class DidDay(val date: LocalDate, val rows: List<DidRow>)

/** What the page says and shows of the records. */
internal data class Did(
    val today: List<TraceRun>,
    val days: List<DidDay>,
    val workedMs: Long,
) {
    val finished: Int get() = today.count { it.end != DidEnd.RUNNING }
    val half: Int get() = today.count { it.end == DidEnd.HALF }
}

/** [name] is what the user calls a task, by its id. */
internal fun did(
    runs: List<TraceRun>,
    now: LocalDateTime,
    halfOnly: Boolean = false,
    zone: ZoneId = ZoneId.systemDefault(),
    name: (String) -> String = { it },
): Did {
    val nowMs = now.atZone(zone).toInstant().toEpochMilli()

    fun day(run: TraceRun) = Instant.ofEpochMilli(run.startedAt).atZone(zone).toLocalDate()
    val sorted = runs.sortedByDescending { it.startedAt }
    val today = sorted.filter { day(it) == now.toLocalDate() }
    val days =
        sorted.filter { !halfOnly || it.end == DidEnd.HALF }.groupBy(::day).map { (date, all) ->
            val rows = mutableListOf<DidRow>()
            all.forEach { run ->
                val title = didTitle(run.title, name)
                val last = rows.lastOrNull()
                // One that is at work stands by itself, so it can be seen.
                if (last?.title == title && last.runs.first().end != DidEnd.RUNNING) rows[rows.lastIndex] = last.copy(runs = last.runs + run) else rows += DidRow(title, listOf(run))
            }
            DidDay(date, rows)
        }
    return Did(today, days, today.sumOf { it.lasted(nowMs) })
}

private val TASK_ID = Regex("^Görev (\\S+)$")

/** The title without what the app put in front of the request; records before 1.7 named a task by its id. */
internal fun didTitle(
    raw: String,
    name: (String) -> String,
): String {
    TASK_ID.matchEntire(raw)?.let { return name(it.groupValues[1]) }
    val own = if (raw.startsWith(MemoryRecall.HEADER.take(HEADER_SEEN))) raw.substringAfter("\n\n", "") else raw
    return own.trim().lineSequence().firstOrNull().orEmpty().ifBlank { name("") }
}

private const val HEADER_SEEN = 40

/** One line of a job's steps: the same tool with the same end, one after the other. */
internal data class DidStep(
    val tool: String,
    val about: String,
    val times: Int,
    val ms: Long,
    val failed: Boolean,
)

internal fun didSteps(steps: List<TraceStep>): List<DidStep> {
    val open = ArrayDeque<TraceStep>()
    val out = mutableListOf<DidStep>()

    fun add(step: DidStep) {
        val last = out.lastOrNull()
        if (last != null && last.tool == step.tool && last.failed == step.failed) {
            out[out.lastIndex] = last.copy(times = last.times + 1, ms = last.ms + step.ms, about = last.about.takeIf { it == step.about }.orEmpty())
        } else {
            out += step
        }
    }
    steps.forEach { step ->
        when (step.kind) {
            "tool_start" -> open += step
            // A result without its call: the record dropped its oldest steps.
            "tool_result" -> open.removeFirstOrNull()?.let { add(DidStep(it.name.orEmpty(), it.detail.orEmpty(), 1, step.durationMs ?: 0, step.isError)) }
        }
    }
    open.forEach { add(DidStep(it.name.orEmpty(), it.detail.orEmpty(), 1, 0, false)) }
    return out
}
