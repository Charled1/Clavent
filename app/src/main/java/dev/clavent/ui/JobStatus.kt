package dev.clavent.ui

import dev.clavent.automation.AgentTask
import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunState

internal enum class JobStatus { DONE, SKIPPED, FAILED, CANCELLED }

internal fun jobStatus(run: QueuedTaskRun): JobStatus =
    when {
        run.state == TaskRunState.FAILED -> JobStatus.FAILED
        run.state == TaskRunState.CANCELLED -> JobStatus.CANCELLED
        AgentTask.conditionUnmet(run.result.orEmpty()) -> JobStatus.SKIPPED
        else -> JobStatus.DONE
    }

internal fun jobHistory(runs: List<QueuedTaskRun>): Map<String, List<QueuedTaskRun>> =
    runs.filter { it.state in setOf(TaskRunState.SUCCEEDED, TaskRunState.FAILED, TaskRunState.CANCELLED) }
        .sortedByDescending { it.endedAt ?: it.createdAt }
        .groupBy { it.request.templateId ?: it.taskId }
