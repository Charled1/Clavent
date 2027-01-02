package dev.clavent.chat

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray

/** One subagent of a conversation (engine android/subagent/list, plugin-guard/subagent-stop.js). The lifecycle
 *  fields (parent/activity/times/tool use/tokens/result) exist only when the engine reports them; absent stays null. */
data class SubagentRow(
    val id: String,
    val name: String,
    val running: Boolean,
    val depth: Int,
    val parentId: String? = null,
    val activity: String? = null,
    val startedAt: Long? = null,
    val finishedAt: Long? = null,
    val toolCount: Int? = null,
    val currentTool: String? = null,
    val tokens: Long? = null,
    val costCny: Double? = null,
    val result: String? = null,
)

enum class SubagentState { RUNNING, STOPPED }

/** A subagent card in the chat (Gece tasarımı C): Durdur while it runs, dimmed "durduruldu" once the user stopped it. */
data class SubagentCard(
    val id: String,
    val name: String,
    val state: SubagentState,
    /** What it was asked to do, in a line. */
    val doing: String? = null,
)

object SubagentCards {
    fun parse(reply: JsonElement?): List<SubagentRow> {
        val agents = (reply as? JsonObject)?.get("agents") ?: return emptyList()
        return runCatching { agents.jsonArray }.getOrDefault(emptyList()).mapNotNull { e ->
            val o = e as? JsonObject ?: return@mapNotNull null
            val id = (o["id"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            SubagentRow(
                id = id,
                name = (o["name"] as? JsonPrimitive)?.contentOrNull ?: id,
                running = (o["running"] as? JsonPrimitive)?.booleanOrNull ?: false,
                depth = (o["depth"] as? JsonPrimitive)?.intOrNull ?: 1,
                parentId = o.text("parentId"),
                activity = o.text("activity"),
                startedAt = o.number("startedAt"),
                finishedAt = o.number("finishedAt"),
                toolCount = o.number("toolCount")?.toInt(),
                currentTool = o.text("currentTool"),
                tokens = o.number("tokens"),
                costCny = (o["costCny"] as? JsonPrimitive)?.doubleOrNull?.takeIf { it >= 0 },
                result = o.text("result"),
            )
        }
    }

    /**
     * The cards: top-level agents only (stopping one stops what it started). A running agent has Durdur; one the user
     * stopped stays dimmed until the turn ends; a finished one leaves.
     */
    fun cards(
        rows: List<SubagentRow>,
        stopped: Set<String>,
    ): List<SubagentCard> =
        rows.filter { it.depth == 1 && (it.running || it.id in stopped) }
            .map { SubagentCard(it.id, it.name, if (it.id in stopped) SubagentState.STOPPED else SubagentState.RUNNING, it.activity) }
}

private fun JsonObject.text(key: String): String? {
    val value = (this[key] as? JsonPrimitive)?.contentOrNull
    return value?.takeIf { it.isNotBlank() }
}

private fun JsonObject.number(key: String): Long? {
    val value = (this[key] as? JsonPrimitive)?.doubleOrNull?.toLong()
    return value?.takeIf { it >= 0 }
}
