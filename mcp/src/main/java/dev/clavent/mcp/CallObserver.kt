package dev.clavent.mcp

import kotlinx.serialization.json.JsonObject

/**
 * Sees every phone tool call after it finished (İş 4b route recording). [inTask] is true for a background task's
 * call; [refused] is true when the policy denied it or asked the user instead of running it.
 */
fun interface CallObserver {
    fun onCall(
        name: String,
        args: JsonObject,
        result: ToolResult,
        inTask: Boolean,
        refused: Boolean,
    )
}
