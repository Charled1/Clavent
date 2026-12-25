package dev.clavent.ui

import dev.clavent.automation.*
import java.time.*
import java.util.Locale

internal data class JobMark(val time: LocalTime, val state: TaskRunState?)

internal data class JobRowDay(val task: AgentTask, val marks: List<JobMark>)

internal data class JobDay(
    val now: LocalDateTime,
    val rows: List<JobRowDay>,
    val paused: List<AgentTask>,
    val mine: List<AgentTask>,
    val today: List<QueuedTaskRun>,
    val next: Pair<AgentTask, LocalDateTime>?,
    val findings: List<AgentTask>,
)

internal fun jobDay(
    tasks: List<AgentTask>,
    runs: List<QueuedTaskRun>,
    now: LocalDateTime,
    agentEnabled: Boolean = true,
    zone: ZoneId = ZoneId.systemDefault(),
): JobDay {
    fun local(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime()
    val all = tasks.filterNot { it.id.startsWith(FILL_ID) }.sortedWith(compareBy({ it.name.lowercase(Locale.ROOT) }, { it.id }))
    val active = all.filter { it.enabled && (agentEnabled || !TaskOrigin.isAgent(it)) }
    val today =
        runs.filter {
            it.state != TaskRunState.QUEUED && it.state != TaskRunState.CANCELLED &&
                local(it.startedAt ?: it.createdAt).toLocalDate() == now.toLocalDate()
        }.sortedByDescending { it.startedAt ?: it.createdAt }
    val byTask = today.groupBy { it.taskId }
    val rows =
        active.map { task ->
            val marks =
                byTask[task.id].orEmpty().map {
                    JobMark(local(it.startedAt ?: it.createdAt).toLocalTime(), it.state)
                }.reversed().toMutableList()
            // Project intervals from the scheduler's actual next wake, never backfill missed ticks.
            var wake = Schedule.nextWake(listOf(task), now, zone)
            while (wake != null && local(wake.atMillis).toLocalDate() == now.toLocalDate()) {
                marks.add(JobMark(local(wake.atMillis).toLocalTime(), null))
                if (task.trigger.type != "interval") break
                wake = Schedule.nextWake(listOf(task.copy(lastRunAt = wake.atMillis)), local(wake.atMillis), zone)
            }
            JobRowDay(task, marks)
        }.sortedBy { it.marks.firstOrNull()?.time ?: LocalTime.MAX }
    return JobDay(
        now,
        rows,
        all.filterNot { it.enabled || TaskOrigin.isAgent(it) },
        all.filter(TaskOrigin::isAgent),
        today,
        Schedule.nextWake(active, now, zone)?.let { it.task to local(it.atMillis) },
        all.filter { it.lastRunAt > 0 && jobLastText(it) != null && it.lastOk == true && !AgentTask.conditionUnmet(it.lastResult.orEmpty()) }.sortedByDescending { it.lastRunAt }.take(2),
    )
}
