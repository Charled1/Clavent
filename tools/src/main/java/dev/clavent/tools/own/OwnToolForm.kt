package dev.clavent.tools.own

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** A tool and the jobs it is tried on, as they were written together. */
@Serializable
data class OwnDraft(
    val tool: OwnTool,
    val samples: List<OwnSample>,
)

/** Reads the parts of a tool the model wrote; a wrong shape becomes an empty field that [OwnToolRules] names. */
internal object OwnToolForm {
    fun input(element: JsonElement): OwnInput {
        val o = element as? JsonObject ?: JsonObject(emptyMap())
        return OwnInput(o.text("name"), o.text("about"), o.text("type"), (o["needed"] as? JsonPrimitive)?.booleanOrNull ?: true)
    }

    fun sample(element: JsonElement): OwnSample {
        val o = element as? JsonObject ?: JsonObject(emptyMap())
        val answers = (o["answers"] as? JsonObject).orEmpty().mapValues { (_, v) -> (v as? JsonPrimitive)?.contentOrNull ?: v.toString() }
        return OwnSample(o.text("name").take(OwnToolRules.MAX_NAME), o["input"] as? JsonObject ?: JsonObject(emptyMap()), answers)
    }

    fun JsonObject.text(key: String): String = (this[key] as? JsonPrimitive)?.contentOrNull.orEmpty()

    fun JsonObject.items(key: String): List<JsonElement> = (this[key] as? JsonArray).orEmpty()
}

/** What the model's letter says: a draft, that it cannot be done, that a tool for it exists, or nothing usable. */
internal sealed interface OwnLetter {
    data class Draft(val draft: OwnDraft) : OwnLetter

    data class Cannot(val why: String) : OwnLetter

    data class Exists(val id: String) : OwnLetter

    data class Broken(val why: String) : OwnLetter

    companion object {
        private val BLOCK = Regex("```[a-zA-Z]*[ \\t]*\\n(.*?)\\n?[ \\t]*```", RegexOption.DOT_MATCHES_ALL)
        private val CANNOT = Regex("(?m)^\\s*CANNOT:\\s*(.+)$")
        private val EXISTS = Regex("(?m)^\\s*EXISTS:\\s*([\\w-]+)")
        private const val MAX_WHY = 200

        fun read(text: String): OwnLetter {
            val blocks = BLOCK.findAll(text).map { it.groupValues[1].trim() }.toList()
            if (blocks.isEmpty()) {
                EXISTS.find(text)?.let { return Exists(it.groupValues[1]) }
                CANNOT.find(text)?.let { return Cannot(it.groupValues[1].trim().take(MAX_WHY)) }
            }
            if (blocks.size != 3) return Broken("the answer must have exactly three blocks: json, run and check")
            val head =
                runCatching { OwnTool.json.parseToJsonElement(blocks[0]) as JsonObject }.getOrNull()
                    ?: return Broken("the first block is not a JSON object")
            return with(OwnToolForm) {
                Draft(
                    OwnDraft(
                        OwnTool(
                            id = head.text("id"),
                            name = head.text("name").trim(),
                            about = head.text("about").trim(),
                            inputs = head.items("inputs").map(::input),
                            may = head.items("may").mapNotNull { (it as? JsonPrimitive)?.contentOrNull },
                            code = blocks[1],
                            check = blocks[2],
                        ),
                        head.items("samples").map(::sample),
                    ),
                )
            }
        }
    }
}
