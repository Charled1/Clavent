package dev.clavent.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * What a task's engine is told about its rule's tools (plugin-mode). It decides nothing: DshApprovals and TaskCalls
 * still refuse what was not approved. It only spares the turns that went into such a refusal and into load_tools.
 */
internal object TaskTools {
    /** The engine's own tools that always ask, so that a task without them approved is refused. */
    private val ASKED = listOf("bash", "read", "read_image", "glob", "grep", "write", "edit")

    /** Each loaded tool is sent with every turn; a long list is loaded as it is needed. */
    private const val LOADED_MOST = 12
    private const val NAMED_MOST = 40

    fun mode(allowed: Set<String>): JsonObject =
        buildJsonObject {
            put("id", "task")
            put("name", "unattended task")
            put(
                "prompt",
                if (allowed.isEmpty()) "No tool that needs approval was approved for this task." else "Tools approved for this task: ${allowed.take(NAMED_MOST).joinToString(", ")}.",
            )
            put("hide", names(ASKED.filter { it !in allowed }))
            put("load", names(if (allowed.size <= LOADED_MOST) allowed - ASKED.toSet() else emptySet()))
        }

    private fun names(list: Collection<String>) = JsonArray(list.map(::JsonPrimitive))
}
