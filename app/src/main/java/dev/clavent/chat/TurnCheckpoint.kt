package dev.clavent.chat

import dev.clavent.mcp.resultEffect
import dev.clavent.mcp.resultNeedsCheck
import dev.clavent.tools.comms.PermissionGate
import dev.clavent.tools.keys.KeyGate

internal enum class Receipt { RETURNED, FAILED, UNKNOWN }

/** Stands in for a result that came back well but is not kept: invisible, and not blank, so the step reads as done. */
internal const val RESULT_WITHHELD = "\u2060"

/** Nothing was done and nothing is unclear: only a permission or a key was missing, and the answer says so (ADR-0152, ADR-0155). */
internal fun ChatItem.Tool.waitsForPermission(): Boolean = result?.let { PermissionGate.onlyMissing(it) || KeyGate.onlyMissing(it) } == true

/** The same result must have the same meaning in the card and the recovery prompt. */
internal fun ChatItem.Tool.receipt(): Receipt {
    val body = result.orEmpty()
    val effect = resultEffect(body)
    return when {
        waitsForPermission() -> Receipt.RETURNED
        isError || effect == "FAILED" -> Receipt.FAILED
        effect == "NEEDS_USER" || resultNeedsCheck(body) ->
            Receipt.UNKNOWN
        body.isBlank() && image == null && filePath.isNullOrBlank() -> Receipt.UNKNOWN
        else -> Receipt.RETURNED
    }
}

/** Count results, never serialize tool arguments, names or message text into a recovery prompt. */
internal data class TurnCheckpoint(val returned: Int, val failed: Int, val unknown: Int) {
    val empty get() = returned + failed + unknown == 0
}

/** The app's prompt that continues an interrupted turn; its mark makes the engine carry the list over (ADR-0081). */
internal fun resumePrompt(vararg parts: String): String = APP_PROMPT_PREFIX + parts.joinToString(" ")

/** The task list the interrupted turn of a reopened chat wrote last; null without one. */
internal fun interruptedSteps(events: List<StreamEvent>): StreamEvent.Steps? =
    (events.lastOrNull { it is StreamEvent.Steps || it is StreamEvent.UserText } as? StreamEvent.Steps)
        ?.takeIf { it.total > 0 }

internal fun turnCheckpoint(items: List<ChatItem>): TurnCheckpoint {
    val last = items.indexOfLast { it is ChatItem.User && !it.queued }
    if (last < 0) return TurnCheckpoint(0, 0, 0)
    val tools = items.subList(last + 1, items.size).filterIsInstance<ChatItem.Tool>()
    val receipts = tools.map { it.receipt() }
    return TurnCheckpoint(
        receipts.count { it == Receipt.RETURNED },
        receipts.count { it == Receipt.FAILED },
        receipts.count { it == Receipt.UNKNOWN },
    )
}
