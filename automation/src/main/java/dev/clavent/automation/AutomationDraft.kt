package dev.clavent.automation

/**
 * A task handed from elsewhere (the "Kur" button of a suggestion card) to the automation screen, which opens its
 * editor with it once. The user sees the time and saves it themselves; nothing is created until then.
 */
class AutomationDraft {
    private var pending: AgentTask? = null

    @Synchronized
    fun offer(task: AgentTask) {
        pending = task
    }

    @Synchronized
    fun take(): AgentTask? = pending.also { pending = null }
}
