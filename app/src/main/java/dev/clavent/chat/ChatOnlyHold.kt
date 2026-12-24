package dev.clavent.chat

import dev.clavent.decision.needsToolsMarkerPrefix
import dev.clavent.decision.startsWithNeedsToolsMarker
import dev.clavent.engine.DshRoute
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** A chat-only turn's starter, as the marker escape re-runs it (full tools, same prompt, same route). */
data class ChatOnlyStarter(
    val text: String,
    val images: List<Pair<String, String>>,
    val route: DshRoute?,
)

/**
 * The held reply of a chat-only turn (extracted from [ChatDshRun]): while the reply could still be the
 * needs-tools marker, its text/reasoning events wait here; diverging text flushes at once through [emit],
 * and a marker at Done is taken by the host's escape instead of reaching the chat.
 */
class ChatOnlyHold(private val emit: (StreamEvent) -> Unit) {
    /** The chat-only starter whose text is held back; null when no chat-only turn is being watched. */
    @Volatile private var starter: ChatOnlyStarter? = null

    /** Text/reasoning events of the held turn, in arrival order; guarded by itself. */
    private val held = mutableListOf<StreamEvent>()

    /** Joined text of the held turn (reasoning excluded), for the marker check. */
    @Volatile private var heldText = ""

    /** A fresh turn's first prompt decides the watch: a chat-only starter arms it, anything else clears it. */
    fun arm(
        mode: JsonObject?,
        starter: ChatOnlyStarter,
    ) {
        clear()
        val id = (mode?.get("id") as? JsonPrimitive)?.contentOrNull
        if (id == "chat-only") this.starter = starter
    }

    fun isArmed(): Boolean = starter != null

    fun escapeReady(): Boolean = starter != null && startsWithNeedsToolsMarker(heldText)

    /** The held starter, cleared: the marker escape re-runs it and the held reply never reaches the chat. */
    fun take(): ChatOnlyStarter? {
        val taken = starter
        clear()
        return taken
    }

    fun clear() {
        synchronized(held) {
            held.clear()
            heldText = ""
        }
        starter = null
    }

    /** Shows everything held so far and stops watching (plain conversation, turn end, or turn loss). */
    fun flush() {
        val copy =
            synchronized(held) {
                val events = held.toList()
                held.clear()
                heldText = ""
                events
            }
        starter = null
        copy.forEach(emit)
    }

    /** One text/reasoning event of the held turn; flushes as soon as the text cannot be the marker. */
    fun hold(e: StreamEvent) {
        val text =
            synchronized(held) {
                held += e
                if (e is StreamEvent.Text) heldText += e.text
                heldText
            }
        if (!startsWithNeedsToolsMarker(text) && !needsToolsMarkerPrefix(text)) flush()
    }
}
