package dev.clavent.chat

import dev.clavent.automation.QueuedTaskRun
import dev.clavent.automation.TaskRunState
import dev.clavent.mcp.ToolEvidence
import dev.clavent.policy.Refusal

// StepState/Step/SummaryKind and the pure step/tray model (stepState, foldSteps, Tray...) live in
// :chat (ChatModel.kt / StepLogic.kt, G2/A1); same package, no import needed. trayEntries stays
// here because the queue types (QueuedTaskRun) still live in :app (automation core pending).

/** Working chats and running scheduled tasks, newest first, at most [limit] rows. */
fun trayEntries(
    chats: List<TrayChat>,
    tasks: List<QueuedTaskRun>,
    limit: Int = 3,
): Tray {
    val all =
        chats.map {
            TrayEntry(it.key, TrayKind.CHAT, it.title, it.steps?.done ?: 0, it.steps?.total ?: 0, it.steps?.items?.let(::activeStep), it.startedAt)
        } +
            tasks.filter { it.state == TaskRunState.RUNNING }.map {
                TrayEntry(it.id, TrayKind.TASK, it.request.name, 0, 0, null, it.startedAt ?: it.createdAt)
            }
    val sorted = all.sortedByDescending { it.startedAt }
    return Tray(sorted.take(limit), (sorted.size - limit).coerceAtLeast(0))
}

/**
 * A completed checklist is not proof. Only inspect tool footers in this turn, never assistant prose; the agent's own
 * check counts because the engine held it to the same footers (ADR-0082).
 */
internal fun turnEvidence(items: List<ChatItem>): ToolEvidence {
    val evidence = ToolEvidence()
    val start = items.indexOfLast { it is ChatItem.User && !it.queued } + 1
    for (index in start until items.size) {
        val item = items[index]
        if (item !is ChatItem.Tool || item.waitsForPermission()) continue
        evidence.record(item.name, item.result.orEmpty(), item.isError)
        if (item.receipt() == Receipt.UNKNOWN) evidence.recordMissing()
    }
    return evidence
}

/** The engine's own words for a call it refused before it began (patch 93): such a call changed nothing. */
private val NOT_RUN = Regex("""^(Error: )?The call to "[^"]+" was not run: """)

private fun ChatItem.Tool.neverRan(): Boolean {
    val said = result.orEmpty()
    // The permission gate says it in its own words, for the phone's tools.
    return isError && (NOT_RUN.containsMatchIn(said) || Refusal.entries.any { said.startsWith(it.message(name.substringAfterLast("__"))) })
}

/** The only doubt of this turn is a call that never ran, so there is no result to go and look at. */
internal fun onlyRefused(items: List<ChatItem>): Boolean =
    turnEvidence(items).needsCheck &&
        !turnEvidence(items.filterNot { it is ChatItem.Tool && it.neverRan() }).needsCheck
