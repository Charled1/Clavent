package dev.clavent.mcp

import kotlinx.serialization.json.JsonElement

/** The transport's request sink (G2/A1 seam): the app's McpHandler implements it in :app. */
fun interface McpRequestHandler {
    suspend fun handle(message: JsonElement): JsonElement?
}
