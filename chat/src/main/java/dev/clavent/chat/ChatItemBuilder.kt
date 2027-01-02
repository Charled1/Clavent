package dev.clavent.chat

import dev.clavent.diag.ContentRedaction
import dev.clavent.mcp.clipToolResult

private const val TOOL_RESULT_LIMIT = 4000

/**
 * Builds chat rows from transcript [events] in order, mirroring the mapping `ChatRun.loadTranscript`
 * applies to a fully loaded history: user/assistant text (redacted), tool uses with their results
 * merged by tool id, reasoning rows and job cards (a saved-running job parks as unknown). Plan-mode
 * and done events produce no rows here; callers own that state. Used for older transcript pages.
 */
fun buildChatItems(
    events: List<StreamEvent>,
    key: () -> String,
): List<ChatItem> {
    val built = mutableListOf<ChatItem>()
    val toolKeys = HashMap<String, String>()
    events.forEach { e ->
        when (e) {
            is StreamEvent.UserText -> built.addUser(ChatItem.User(key(), ContentRedaction.text(e.text), messageId = e.id))
            is StreamEvent.Text -> built += ChatItem.Assistant(key(), ContentRedaction.text(e.text))
            is StreamEvent.ToolUse -> {
                val k = key()
                toolKeys[e.id] = k
                built += ChatItem.Tool(k, e.name.removePrefix("mcp__phone__"), ContentRedaction.text(e.summary))
            }
            is StreamEvent.ToolResult -> applyToolResult(built, toolKeys, e)
            is StreamEvent.Reasoning -> built += ChatItem.Reasoning(key(), e.text)
            is StreamEvent.Job -> {
                val info = if (e.info.running) e.info.copy(status = JobInfo.UNKNOWN) else e.info
                val merged = upsertJob(built, info, key)
                built.clear()
                built.addAll(merged)
            }
            else -> Unit
        }
    }
    return built
}

private fun applyToolResult(
    built: MutableList<ChatItem>,
    toolKeys: Map<String, String>,
    e: StreamEvent.ToolResult,
) {
    val k = toolKeys[e.toolUseId] ?: return
    val i = built.indexOfFirst { it.key == k }
    if (i >= 0) {
        val redacted = clipToolResult(ContentRedaction.text(e.text), TOOL_RESULT_LIMIT)
        built[i] = (built[i] as ChatItem.Tool).copy(result = redacted, isError = e.isError)
    }
}

/** The same words again with nothing between them are one message that was asked of two models; it shows once. */
fun MutableList<ChatItem>.addUser(said: ChatItem.User) {
    if ((lastOrNull() as? ChatItem.User)?.text == said.text) removeAt(lastIndex)
    add(said)
}
