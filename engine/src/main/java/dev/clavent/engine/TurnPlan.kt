package dev.clavent.engine

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/** A single turn owns its checklist. All operations run under the TurnWork lock. */
internal class TurnPlan(private val emit: (JsonObject) -> Unit) {
    private var rows = emptyList<JsonObject>()
    private var blocked: String? = null
    private var needsResult = false
    var revision = 0
        private set
    var version = 0
        private set

    fun remaining() = rows.filter { it.word("status") != "completed" }.map { it.word("content").take(200) }.take(20)

    val open get() = rows.count { it.word("status") != "completed" }
    val waiting get() = blocked != null
    val active get() = rows.firstOrNull { it.word("status") == "in_progress" }?.word("content")

    private fun completed(items: List<JsonObject>) = items.filter { it.word("status") == "completed" }.map { it.word("content") }

    /** A revision changes the next action, never the history. A plan edit is not evidence of success. */
    fun replace(args: JsonObject): String? {
        val items = args["todos"] as? JsonArray ?: return "Send the whole todos list."
        val next = items.filterIsInstance<JsonObject>()
        val whole = next.all { it.word("content").isNotBlank() && it.word("status") in setOf("completed", "in_progress", "pending") }
        if (next.isEmpty() || next.size != items.size || !whole) {
            return "Each step needs content and status (completed, in_progress or pending)."
        }
        val done = completed(rows)
        val proposed = completed(next)
        if (waiting || revision > 0) {
            val remaining = proposed.toMutableList()
            if (!done.all { remaining.remove(it) }) return "Keep every completed step unchanged in todo_write."
            if (needsResult && (remaining.isNotEmpty() || next.none { it.word("status") == "in_progress" })) return "Do not mark progress until a replacement action succeeds."
        }
        if (waiting) {
            val replacement = next.singleOrNull { it.word("status") == "in_progress" }?.word("content")
            if (replacement == null || replacement.trim() == blocked?.trim() || replacement in done) {
                return "Choose a different next action, mark it in_progress, or use task_abort if blocked."
            }
            blocked = null
            revision++
        }
        rows = next
        publish()
        return null
    }

    fun failed(): String {
        if (open == 0) return "If this is multi-step work, use todo_write to plan the remaining steps. Do not repeat an uncertain action."
        if (!waiting) {
            blocked = active ?: rows.first { it.word("status") != "completed" }.word("content")
            needsResult = true
            rows =
                rows.map {
                    if (it.word("status") == "in_progress") JsonObject(it + ("status" to JsonPrimitive("pending"))) else it
                }
            publish()
        }
        return REVISE
    }

    fun succeeded() {
        if (!waiting) needsResult = false
    }

    private fun publish() {
        version++
        emit(
            buildJsonObject {
                put("type", "todo/write")
                putJsonObject("data") {
                    put("todos", JsonArray(rows))
                    put("replanning", waiting)
                    put("revision", revision)
                }
            },
        )
    }

    companion object {
        const val REVISE = "The active step is blocked. Call todo_write before another action. Keep completed steps unchanged and replace the blocked step with a different in_progress action. Verify uncertain results first. Do not bypass a refusal. Use task_abort if no safe plan remains."
    }
}
