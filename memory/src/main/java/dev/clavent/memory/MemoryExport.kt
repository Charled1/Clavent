package dev.clavent.memory

import kotlinx.serialization.json.Json

/**
 * JSON export of the explicit memories (Memory screen "Export memory"): structured text chosen over
 * Markdown because a round-trip must preserve kind, source and timestamps, which a rendered note
 * would drop. Parsing is all-or-nothing: unreadable text yields null instead of a partial list.
 */
object MemoryExport {
    private val json = Json { ignoreUnknownKeys = true }

    fun serialize(memories: List<UserMemory>): String = json.encodeToString(memories)

    fun parse(text: String): List<UserMemory>? =
        runCatching { json.decodeFromString<List<UserMemory>>(text) }.getOrNull()
}
