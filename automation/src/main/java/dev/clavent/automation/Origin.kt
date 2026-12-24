package dev.clavent.automation

/**
 * E2: the chat a task or run belongs to (spec 2026-11-28-chat-tasks-design). The engine does not tell the phone which
 * session made a tool call, so an agent tool binds to the open chat only when that chat is the one thing working:
 * its turn is running and no background task run is. Anything ambiguous stays unbound — better unlisted than listed
 * under the wrong chat. User actions (save as task, run a template) pass the open chat's session directly.
 */
object Origin {
    fun of(
        chatBusy: Boolean,
        chatSession: String?,
        backgroundRunning: Boolean,
    ): String? = chatSession?.takeIf { chatBusy && !backgroundRunning && it.isNotBlank() }
}
