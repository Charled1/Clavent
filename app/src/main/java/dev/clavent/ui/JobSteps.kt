package dev.clavent.ui

import dev.clavent.chat.ChatItem
import dev.clavent.chat.RESULT_WITHHELD
import dev.clavent.chat.Receipt
import dev.clavent.chat.StreamEvent
import dev.clavent.chat.receipt
import dev.clavent.ui.chat.StepText
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** A live projection. Never keep tool payloads or screenshots after a task. */
internal class JobSteps {
    data class Snapshot(val session: String = "", val steps: List<ChatItem.Tool> = emptyList())

    private val current = MutableStateFlow(Snapshot())
    val state = current.asStateFlow()

    fun accept(
        session: String,
        event: StreamEvent,
    ) {
        current.update { old ->
            val steps = if (old.session == session) old.steps else emptyList()
            when (event) {
                is StreamEvent.ToolUse -> {
                    // Of the arguments only the site of a page is kept, so the card can say where it is looking.
                    val step = ChatItem.Tool(event.id, event.name, StepText.site(event.summary).orEmpty())
                    Snapshot(session, (steps + step).takeLast(MAX_STEPS))
                }
                is StreamEvent.ToolResult ->
                    Snapshot(
                        session,
                        steps.map {
                            if (it.key == event.toolUseId) it.settled(event) else it
                        },
                    )
                is StreamEvent.Done -> Snapshot()
                else -> old
            }
        }
    }

    /** The verdict of the result without the result. */
    private fun ChatItem.Tool.settled(event: StreamEvent.ToolResult): ChatItem.Tool {
        val receipt = copy(result = event.text, isError = event.isError).receipt()
        val returned = receipt == Receipt.RETURNED || event.image != null
        return copy(result = if (receipt != Receipt.FAILED && returned) RESULT_WITHHELD else "", isError = receipt == Receipt.FAILED)
    }

    private companion object {
        const val MAX_STEPS = 8
    }
}
