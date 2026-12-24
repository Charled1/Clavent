package dev.clavent.chat

import kotlinx.serialization.json.Json

// G2/A1: the pure step/tray model extracted from TaskCard.kt (app), which keeps trayEntries()
// (it needs the automation queue types that still live in :app).

/** dsh todo status → [StepState]; unknown values count as pending. */
fun stepState(status: String?): StepState =
    when (status) {
        "completed" -> StepState.DONE
        "in_progress" -> StepState.ACTIVE
        else -> StepState.PENDING
    }

/** A plan line that is JSON and not a sentence. It stays in the engine's log; no screen shows it. */
fun isRawData(text: String): Boolean {
    val t = text.trim()
    if (t.startsWith("{\"")) return true
    val whole = t.startsWith("{") && t.endsWith("}") || t.startsWith("[") && t.endsWith("]") && '"' in t
    return whole && runCatching { Json.parseToJsonElement(t) }.isSuccess
}

/** What the agent is doing now: the step in progress, else the first one still waiting; null when all are done. */
fun activeStep(items: List<Step>): String? =
    (items.firstOrNull { it.state == StepState.ACTIVE } ?: items.firstOrNull { it.state == StepState.PENDING })?.text

/** The card's step list: [doneHidden] finished steps folded into one count, then the steps [shown]. */
data class FoldedSteps(val doneHidden: Int, val shown: List<Step>)

/** Up to [max] steps are shown as they are; a longer list folds its finished steps into one count. */
fun foldSteps(
    items: List<Step>,
    max: Int = 6,
): FoldedSteps {
    if (items.size <= max) return FoldedSteps(0, items)
    val done = items.count { it.state == StepState.DONE }
    return FoldedSteps(done, items.filter { it.state != StepState.DONE })
}

/** The one-line summary a turn that kept a todo list leaves in the chat; null without a list. */
fun taskSummary(
    key: String,
    steps: StreamEvent.Steps?,
    startedAt: Long,
    now: Long,
    stopped: Boolean,
): ChatItem.TaskSummary? {
    if (steps == null || steps.total == 0) return null
    return ChatItem.TaskSummary(key, steps.items, steps.done, steps.total, stopped, (now - startedAt).coerceAtLeast(0))
}

/** A working chat other than the open one, as the tray sees it. */
data class TrayChat(val key: String, val title: String, val steps: StreamEvent.Steps?, val startedAt: Long)

enum class TrayKind { CHAT, TASK }

data class TrayEntry(
    val key: String,
    val kind: TrayKind,
    val title: String,
    val done: Int,
    val total: Int,
    val active: String?,
    val startedAt: Long,
)

/** The tray's rows and how many more works run beyond them. */
data class Tray(val entries: List<TrayEntry>, val more: Int)
