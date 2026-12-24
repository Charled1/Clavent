package dev.clavent.ui.chat

import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.Schedule
import dev.clavent.automation.TaskRunState
import dev.clavent.automation.mayRunFromSnapshot
import dev.clavent.chat.ChatItem
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

internal enum class ThreadPhase { DONE, ATTENTION, RUNNING, PLANNED }

internal data class ThreadEvent(
    val time: Long,
    val name: String,
    val phase: ThreadPhase,
)

internal fun threadTimeline(
    tasks: List<AgentTask>,
    runs: List<QueuedTaskRun>,
    now: LocalDateTime,
    zone: ZoneId,
): List<ThreadEvent> {
    fun today(time: Long) = Instant.ofEpochMilli(time).atZone(zone).toLocalDate() == now.toLocalDate()

    val known = tasks.mapTo(mutableSetOf()) { it.id }
    val past =
        runs.mapNotNull { run ->
            val stamp = run.startedAt ?: run.createdAt
            if (!today(stamp) || run.state == TaskRunState.CANCELLED) return@mapNotNull null
            // A deleted task's stale run stays off the timeline; snapshot (batch/template) runs keep theirs.
            if (isDeletedTaskResult(run.result)) return@mapNotNull null
            if (run.taskId !in known && !mayRunFromSnapshot(run.request)) return@mapNotNull null
            val phase =
                when {
                    run.needsAttention -> ThreadPhase.ATTENTION
                    run.state == TaskRunState.RUNNING -> ThreadPhase.RUNNING
                    run.state == TaskRunState.QUEUED -> ThreadPhase.PLANNED
                    else -> ThreadPhase.DONE
                }
            ThreadEvent(stamp, run.request.name, phase)
        }
    val upcoming =
        tasks.mapNotNull { task ->
            val next = Schedule.nextWake(listOf(task), now, zone) ?: return@mapNotNull null
            if (today(next.atMillis)) ThreadEvent(next.atMillis, task.name, ThreadPhase.PLANNED) else null
        }
    return (past + upcoming).sortedBy { it.time }
}

internal fun calmEligible(
    card: BackgroundCard?,
    lastVisit: Long,
): Boolean = card != null && card.time <= lastVisit && card.body.isNotBlank()

/** Imported history has no local send time. Keep it before today's messages. */
internal data class ThreadTimeline(
    val briefBefore: String?,
    val before: Map<String?, List<BackgroundCard>>,
)

/** The row of the list that opens with today's summary; [keys] are the rows in order, null when none does. */
internal fun todayRow(
    placement: ThreadTimeline,
    keys: List<String>,
): Int? = (placement.briefBefore?.let { keys.indexOf(it) } ?: keys.size).takeIf { it >= 0 }

internal fun threadPlacement(
    users: List<ChatItem.User>,
    cards: List<BackgroundCard>,
    today: Long,
    timestamp: (String) -> Long,
): ThreadTimeline {
    val turns = users.mapNotNull { user -> user.messageId?.let { user.key to timestamp(it) } }

    fun next(time: Long) = turns.firstOrNull { it.second >= time }?.first

    return ThreadTimeline(next(today), cards.groupBy { next(it.time) })
}
