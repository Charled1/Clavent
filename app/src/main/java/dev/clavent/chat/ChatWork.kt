package dev.clavent.chat

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One tool call of a running turn: its name and the one-line summary of its arguments. */
data class ToolStep(
    val name: String,
    val summary: String = "",
) {
    /** The argument the summary names ("name: WhatsApp"), as the tool got it. */
    val args: JsonObject
        get() {
            val key = summary.substringBefore(": ", "").takeIf { k -> k.isNotEmpty() && k.all { it.isLetterOrDigit() || it == '_' } }
            return JsonObject(if (key == null) emptyMap() else mapOf(key to JsonPrimitive(summary.substringAfter(": "))))
        }
}

/** What the working chats are at: how many, the step under way, and the last steps that worked out. */
data class ChatWork(
    val running: Int = 0,
    val tool: ToolStep? = null,
    val done: List<ToolStep> = emptyList(),
)

/** How a turn ended, for the bubble. [ANSWERED]: it only spoke, no step was taken. */
enum class TurnEnd { DONE, ANSWERED, CHECK, FAILED, STOPPED }

private const val DONE_KEPT = 6

/** Writing the plan down is not a step. */
private fun ChatItem.Tool.isPlan() = name.substringAfterLast("__").lowercase().startsWith("todo")

/** The tool calls of the turn under way: only what came after the user's last delivered message, so none of an earlier task. */
internal fun turnTools(items: List<ChatItem>): List<ChatItem.Tool> {
    val start = items.indexOfLast { it is ChatItem.User && !it.queued }
    return items.subList(start + 1, items.size).filterIsInstance<ChatItem.Tool>().filterNot { it.isPlan() }
}

internal fun turnWork(tools: List<ChatItem.Tool>): ChatWork =
    ChatWork(
        running = 1,
        tool = tools.lastOrNull { !it.done }?.let { ToolStep(it.name, it.summary) },
        done = tools.filter { it.done && it.receipt() == Receipt.RETURNED }.takeLast(DONE_KEPT).map { ToolStep(it.name, it.summary) },
    )

/** All chats together, (busy, work) each. The steps of several are not mixed into one list. */
internal fun chatWork(runs: List<Pair<Boolean, ChatWork>>): ChatWork {
    val busy = runs.filter { it.first }.map { it.second }
    return when (busy.size) {
        0 -> ChatWork()
        1 -> busy.single().copy(running = 1)
        else -> ChatWork(running = busy.size)
    }
}

/** How a finished turn is told. */
internal fun turnEnd(
    stopped: Boolean,
    isError: Boolean,
    uncertain: Boolean,
    items: List<ChatItem>,
): TurnEnd =
    when {
        stopped -> TurnEnd.STOPPED
        isError -> TurnEnd.FAILED
        uncertain -> TurnEnd.CHECK
        turnTools(items).isEmpty() -> TurnEnd.ANSWERED
        else -> TurnEnd.DONE
    }
