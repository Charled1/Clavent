package dev.clavent.engine

import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject

/** Invoked after ordinary policy approval and before dispatch to the terminal or server. */
fun interface WriteGuard {
    suspend fun run(
        name: String,
        args: JsonObject,
        execute: suspend () -> ToolResult,
    ): ToolResult
}
