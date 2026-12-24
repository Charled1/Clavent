package dev.clavent.automation

/** What "Tasks in this chat" shows: tasks created in the chat and runs started from it (newest first). */
data class ChatTaskView(val tasks: List<AgentTask>, val runs: List<QueuedTaskRun>)

/** E2 (spec 2026-11-28-chat-tasks-design): selects one chat's tasks and runs by their origin. */
object ChatTasks {
    fun of(
        session: String?,
        tasks: List<AgentTask>,
        runs: List<QueuedTaskRun>,
        limit: Int = 20,
    ): ChatTaskView {
        if (session.isNullOrBlank()) return ChatTaskView(emptyList(), emptyList())
        return ChatTaskView(
            tasks.filter { it.originSession == session },
            runs.filter { it.request.originSession == session }
                .sortedWith(compareByDescending<QueuedTaskRun> { it.createdAt }.thenByDescending { it.sequence })
                .take(limit),
        )
    }
}
