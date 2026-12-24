package dev.clavent.chat

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

/**
 * OpenCode 1.19 `run --format json` NDJSON satırı → StreamEvent. Doğrulanmış şema: PLAN.md §11 Faz 0.
 */
object OpenCodeStreamParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parse(line: String): List<StreamEvent> {
        val obj = runCatching { json.parseToJsonElement(line) as? JsonObject }.getOrNull() ?: return emptyList()
        val sessionId = obj.str("sessionID").orEmpty()
        val part = obj["part"] as? JsonObject
        return when (obj.str("type")) {
            "step_start" -> listOf(StreamEvent.Init(sessionId))
            "text" -> listOfNotNull(part?.str("text")?.takeIf { it.isNotEmpty() }?.let { StreamEvent.Text(it) })
            "tool_use" -> {
                val state = part?.get("state") as? JsonObject ?: return emptyList()
                val callId = part?.str("callID").orEmpty()
                val tool = part?.str("tool").orEmpty()
                when (state.str("status")) {
                    "running" -> listOf(StreamEvent.ToolUse(callId, tool, StreamParser.summarize(state["input"] as? JsonObject)))
                    "complete" -> {
                        val output = state["output"]
                        val text =
                            when (output) {
                                is JsonPrimitive -> output.contentOrNull.orEmpty()
                                null -> ""
                                else -> output.toString()
                            }
                        listOf(StreamEvent.ToolResult(callId, text, false))
                    }
                    "error" -> listOf(StreamEvent.ToolResult(callId, state.str("error") ?: "tool failed", true))
                    else -> emptyList()
                }
            }
            "step_finish" -> {
                if (part?.str("reason") != "stop") return emptyList() // "tool-calls": the turn keeps going.
                val cost = (part?.get("cost") as? JsonPrimitive)?.doubleOrNull
                val tokens = ((part?.get("tokens") as? JsonObject)?.get("total") as? JsonPrimitive)?.longOrNull ?: 0L
                listOf(StreamEvent.Done(sessionId, false, null, cost, emptyList(), tokens))
            }
            else -> emptyList()
        }
    }

    private fun JsonObject.str(key: String) = (this[key] as? JsonPrimitive)?.contentOrNull
}
