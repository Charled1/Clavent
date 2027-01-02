package dev.clavent.brain

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Locale

/**
 * Every tool costs words in every step. Those in [near] are shown in full from the start; the model finds the rest with
 * [FIND] and uses them through [RUN], so the list it was given never changes in the middle of a conversation.
 */
class ToolShelf(
    private val all: List<ToolCard>,
    near: Set<String>,
) {
    private val byName = all.associateBy { it.name }
    private val shown = all.filter { it.name in near }
    private val far = all.filter { it.name !in near }

    val cards: List<ToolCard> = if (far.isEmpty()) shown else shown + listOf(FIND_CARD, RUN_CARD)

    /** The answer to a [FIND] call, null for every other tool. */
    fun find(call: BrainCall): String? {
        if (call.tool != FIND || far.isEmpty()) return null
        val words = call.arguments.word("query").lowercase(Locale.ROOT).split(BREAK).filter { it.length > 1 }
        val hits =
            far
                .map { card -> card to words.sumOf { score(card, it) } }
                .filter { it.second > 0 }
                .sortedByDescending { it.second }
                .take(HITS)
                .map { it.first }
        if (hits.isEmpty()) return "Nothing fits. All other tools: " + far.joinToString(", ") { it.name }
        return hits.joinToString("\n\n") { "${it.name}\n${it.about.trim()}\narguments: ${it.schema}" }
    }

    private fun score(
        card: ToolCard,
        word: String,
    ) = when {
        word in card.name.lowercase(Locale.ROOT) -> IN_NAME
        word in card.about.lowercase(Locale.ROOT) -> 1
        else -> 0
    }

    /** The call as it is meant: what [RUN] names, or the call itself. Null when there is no such tool on this shelf. */
    fun meant(call: BrainCall): BrainCall? {
        if (call.tool != RUN) return call.takeIf { it.tool in byName }
        val card = byName[call.arguments.word("name")] ?: return null
        return call.copy(tool = card.name, arguments = given(call.arguments["arguments"]), write = card.write, resource = card.resource)
    }

    companion object {
        const val FIND = "tool_find"
        const val RUN = "tool_run"
        private const val HITS = 5
        private const val IN_NAME = 3
        private val BREAK = Regex("[^\\p{L}\\p{N}]+")

        /** The name and arguments a call is about, for whoever shows or reads it: what [RUN] names, or the call's own. */
        fun named(
            tool: String,
            arguments: JsonObject,
        ): Pair<String, JsonObject> {
            val inner = arguments.word("name")
            return if (tool == RUN && inner.isNotBlank()) inner to given(arguments["arguments"]) else tool to arguments
        }

        /** Some models hand in the object itself, whatever the card says. */
        private fun given(arguments: JsonElement?): JsonObject =
            arguments as? JsonObject
                ?: (arguments as? JsonPrimitive)?.contentOrNull?.let { runCatching { Json.parseToJsonElement(it) as? JsonObject }.getOrNull() }
                ?: JsonObject(emptyMap())

        private fun JsonObject.word(name: String) = (get(name) as? JsonPrimitive)?.contentOrNull.orEmpty()

        private fun schema(
            required: List<String>,
            properties: kotlinx.serialization.json.JsonObjectBuilder.() -> Unit,
        ) = buildJsonObject {
            put("type", "object")
            putJsonObject("properties", properties)
            putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
        }

        private val FIND_CARD =
            ToolCard(
                FIND,
                "Finds more tools by what they do. Gives each tool's name, what it does and its arguments; use it with $RUN.",
                schema(listOf("query")) {
                    putJsonObject("query") {
                        put("type", "string")
                        put("description", "A few English words, e.g. calendar add event")
                    }
                },
                write = false,
            )

        // A write to the brain, since it cannot know which tool is meant: such calls go one after another.
        private val RUN_CARD =
            ToolCard(
                RUN,
                "Runs a tool that $FIND gave.",
                schema(listOf("name", "arguments")) {
                    putJsonObject("name") { put("type", "string") }
                    // Words, not an open object: Gemini breaks off a call whose object has no named fields.
                    putJsonObject("arguments") {
                        put("type", "string")
                        put("description", "The tool's arguments as one JSON object, e.g. {\"n\": 5}; {} for none")
                    }
                },
                write = true,
            )
    }
}
