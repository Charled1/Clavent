package dev.clavent.automation

/**
 * B7 runaway brake (report B.4): after [LIMIT] consecutive failed runs an agent-created task switches
 * itself off with the visible [WakeSkipReason.AUTO_PAUSED] reason. A success resets the counter, and a
 * manual resume ([resumed]) clears both. User tasks are never touched: the counter stays at zero.
 */
object FailureBrake {
    const val LIMIT = 3

    fun afterFinish(
        task: AgentTask,
        ok: Boolean,
    ): AgentTask {
        val next = task.consecutiveFailures + 1
        return when {
            !TaskOrigin.isAgent(task) -> task
            ok -> task.copy(consecutiveFailures = 0, lastSkipReason = clearedSkip(task))
            next >= LIMIT ->
                task.copy(
                    consecutiveFailures = next,
                    enabled = false,
                    lastSkipReason = WakeSkipReason.AUTO_PAUSED.code,
                )
            else -> task.copy(consecutiveFailures = next)
        }
    }

    /** The task as the user resumes it: fresh counter, auto-pause reason cleared (other reasons stay). */
    fun resumed(task: AgentTask): AgentTask = task.copy(consecutiveFailures = 0, lastSkipReason = clearedSkip(task))

    /** Whether finishing [task] with [ok] trips the brake (audited by the caller). */
    fun tripped(
        task: AgentTask,
        ok: Boolean,
    ): Boolean = TaskOrigin.isAgent(task) && !ok && task.consecutiveFailures + 1 >= LIMIT

    private fun clearedSkip(task: AgentTask): String? =
        if (task.lastSkipReason == WakeSkipReason.AUTO_PAUSED.code) null else task.lastSkipReason
}
