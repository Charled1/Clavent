package dev.clavent.chat

import dev.clavent.engine.DshRoute
import kotlinx.serialization.json.JsonObject

/**
 * One message waiting for (or running on) the engine: its text and attachments, the tool limits of the turn it
 * starts, and its model route. The marker-escape and backup-chain re-runs are the same message again ([rerun]).
 */
internal class Outgoing(
    val text: String,
    val images: List<Pair<String, String>>,
    /** Tool limits for the turn this message starts (ADR-0037 D4); ignored for a steer. */
    val mode: JsonObject? = null,
    val route: DshRoute? = null,
    /** A re-run of an earlier starter (marker escape, backup chain): no second user row in the chat. */
    val rerun: Boolean = false,
) {
    @Volatile var messageId: String? = null
}
