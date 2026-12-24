package dev.clavent.automation

/** Everything [TaskAudit.runLine] needs about one finished run (kept together: eight bare counts/flags). */
data class RunAuditInput(
    val taskId: String,
    val triggerType: String,
    val eventKind: String?,
    val ok: Boolean,
    val conditionUnmet: Boolean,
    val battery: Int?,
    val runs: Int,
    val failures: Int,
)

/**
 * B7 audit lines for agent-task runs and skips (report B.7): one line each, written through the existing
 * audit path. Counts and codes only — never a prompt, a result or notification content (CLAUDE.md rule 6).
 */
object TaskAudit {
    fun runLine(input: RunAuditInput): String {
        val result =
            when {
                input.conditionUnmet -> "condition_unmet"
                input.ok -> "ok"
                else -> "failed"
            }
        val kindText = input.eventKind?.let { " kind=$it" }.orEmpty()
        val batteryText = input.battery?.toString() ?: "unknown"
        return "task_run id=${input.taskId} origin=agent trigger=${input.triggerType}$kindText " +
            "result=$result battery=$batteryText runs=${input.runs} failures=${input.failures}"
    }

    fun skipLine(
        taskId: String,
        reasonCode: String,
        runsToday: Int,
        maxRunsPerDay: Int,
    ): String = "task_skip id=$taskId origin=agent reason=$reasonCode runs=$runsToday/$maxRunsPerDay"

    fun pauseLine(
        taskId: String,
        consecutiveFailures: Int,
    ): String = "task_pause id=$taskId origin=agent reason=consecutive_failures count=$consecutiveFailures"

    fun agentJobsLine(
        enabled: Boolean,
        agentTaskCount: Int,
    ): String = "agent_jobs enabled=$enabled count=$agentTaskCount"
}
