package dev.clavent.engine

import dev.clavent.brain.BrainEvent
import dev.clavent.brain.ToolShelf
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * The brain's lines written the way the app's history, chat and progress already read them, so a run looks the same to
 * them whichever engine did it.
 */
object BrainEvents {
    fun of(e: BrainEvent): List<JsonObject> =
        when (e.type) {
            "turn/started" ->
                listOf(
                    event("turn/start") { put("turn", 1) },
                    user(e.word("clientMessageId"), e.word("input")),
                )
            "message/completed" -> said(e)
            "call/ended" -> listOf(ended(e))
            "turn/ended" -> end(e)
            else -> emptyList()
        }

    fun user(
        id: String,
        text: String,
    ) = event("user/message") {
        put("id", id)
        put("content", words(text))
    }

    /** Words of the agent's that no model step carried. */
    fun reply(text: String) = event("assistant/message") { putJsonObject("message") { put("content", words(text)) } }

    fun start() = event("turn/start") { put("turn", 1) }

    fun end() = event("turn/end") { putJsonObject("reason") { put("kind", "completed") } }

    fun retrying(
        attempt: Int,
        of: Int,
    ) = buildJsonObject {
        put("type", "llm/retry")
        putJsonObject("data") {
            put("attempt", attempt)
            put("maxAttempts", of)
        }
    }

    fun planning(on: Boolean) =
        buildJsonObject {
            put("type", "plan/mode")
            putJsonObject("data") { put("active", on) }
        }

    fun failed(why: String) =
        buildJsonObject {
            put("type", "turn/end")
            putJsonObject("data") {
                putJsonObject("reason") {
                    put("kind", "error")
                    putJsonObject("error") { put("message", why) }
                }
            }
        }

    private fun said(e: BrainEvent): List<JsonObject> {
        val calls = (e.data["calls"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
        val text = e.word("text")
        return listOf(event("assistant/message") { putJsonObject("message") { put("content", words(text)) } }).takeIf { text.isNotBlank() }.orEmpty() +
            calls.map { c ->
                // The chat goes by the tool's own name: its words, its cards and its receipts.
                val (tool, arguments) = ToolShelf.named(c.word("tool"), c["arguments"] as? JsonObject ?: JsonObject(emptyMap()))
                event("tool/call") {
                    put("callId", c.word("callId"))
                    put("name", tool)
                    put("arguments", arguments.toString())
                }
            }
    }

    private fun ended(e: BrainEvent): JsonObject {
        val effect = e.word("effect")
        val why = e.word("error")
        return event("tool/result") {
            putJsonObject("message") {
                put("toolCallId", e.word("callId"))
                put("content", words(e.word("output").ifEmpty { why }.withFooter(effect)))
                put("isError", effect in BAD || why.isNotEmpty())
            }
        }
    }

    /** The tool contract's last line is what every reader of a result looks for. */
    private fun String.withFooter(effect: String) = if (trimEnd().substringAfterLast('\n').startsWith("effect: ")) this else "$this\n\neffect: $effect"

    private fun end(e: BrainEvent): List<JsonObject> {
        val reason = e.word("reason")
        val tokens = (e.data["tokens"] as? JsonPrimitive)?.longOrNull ?: 0
        // The end carries no tokens in the app's form; they ride on a last, empty message.
        return listOf(
            event("assistant/message") {
                putJsonObject("message") { putJsonArray("content") {} }
                putJsonObject("usage") { put("inputTokens", tokens) }
            },
            event("turn/end") {
                e.data["costUsd"]?.let { put("costUsd", it) }
                putJsonObject("reason") {
                    if (reason == "completed") {
                        put("kind", "completed")
                    } else {
                        put("kind", "error")
                        putJsonObject("error") { put("message", e.word("message").ifBlank { reason }) }
                    }
                }
            },
        )
    }

    private fun event(
        type: String,
        data: JsonObjectBuilder.() -> Unit,
    ) = buildJsonObject {
        put("type", type)
        putJsonObject("data", data)
    }

    private fun words(text: String) =
        buildJsonArray {
            add(
                buildJsonObject {
                    put("type", "text")
                    put("text", text)
                },
            )
        }

    private fun BrainEvent.word(name: String) = data.word(name)

    private fun JsonObject.word(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

    private val BAD = setOf("FAILED", "NEEDS_USER", "UNKNOWN")
}

/** How far a turn is, told after each answer: nothing ends it by itself, so the user can see when it goes in circles. */
class BrainPace {
    private var steps = 0
    private var most = 0
    private var tool = ""
    private var again = 0

    fun of(e: BrainEvent): JsonObject? {
        fun word(name: String) = (e.data[name] as? JsonPrimitive)?.contentOrNull.orEmpty()
        when (e.type) {
            "message/completed" -> steps++
            "call/repeated" -> {
                again++
                val times = word("times").toIntOrNull() ?: 2
                if (times >= most) {
                    most = times
                    tool = word("tool")
                }
            }
            else -> return null
        }
        return buildJsonObject {
            put("type", "turn/pace")
            putJsonObject("data") {
                put("steps", steps)
                if (most > 1) {
                    put("again", again)
                    put("tool", tool)
                    put("times", most)
                }
            }
        }
    }
}
