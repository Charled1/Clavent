package dev.clavent.engine

import kotlinx.serialization.json.JsonObject

/** One approval the engine asks for (G2/A1: extracted from DshClient so :policy can decide on it). */
data class ApprovalRequest(
    val sessionId: String,
    val toolName: String,
    val reason: String?,
    val input: JsonObject,
)
