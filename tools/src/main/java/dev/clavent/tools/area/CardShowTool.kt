package dev.clavent.tools.area

import dev.clavent.chat.CardPart
import dev.clavent.chat.OwnCard
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.TaskCalls
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The agent's own card: it lays ready-made parts out for the question at hand, the app draws them (ADR-0153). */
class CardShowTool : PhoneTool {
    override val name = OwnCard.TOOL
    override val description =
        """
        Puts a card you lay out yourself under your reply. Use it when a table, a few figures, a before and after or a
        choice says it better than sentences; not for a plain answer, and not for what area_card or a tool's own card
        already shows. One question per card. Figures and prices only from tools or pages you read, with a source part for
        them. The user's answer comes as their next message: after the card say one short sentence and end your turn.
        Never ask for a password, a code or a key. Permissions, payments, orders and installs have cards of their own.

        Parts, in order; the first is the title:
        title{text} text{text} preview{text} status{text,tone:good|warn|bad|plain} info{label,value} number{label,value}
        change{label,from,to} list{items} table{items: column names, rows: cells; 3 columns and 6 rows at most}
        progress{label,percent} choice{label,items} input{label} source{label,url}
        button{action: answer (sends the choice and inputs; needed with them) | yes (agrees to the title) | open (an area, with area)}
        At most one button; the app names it. Policy: read runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val needsUnlock = false
    override val group = "app"
    override val inputSchema =
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                text("plain", "The whole card in one sentence, for where it cannot be drawn")
                putJsonObject("parts") {
                    put("type", "array")
                    putJsonObject("items") {
                        put("type", "object")
                        putJsonObject("properties") {
                            oneOf("kind", OwnCard.KINDS)
                            listOf("text", "label", "value", "from", "to", "url").forEach { text(it) }
                            oneOf("tone", OwnCard.TONES)
                            oneOf("action", OwnCard.ACTIONS)
                            oneOf("area", AreaCardTool.AREAS)
                            putJsonObject("percent") { put("type", "integer") }
                            putJsonObject("items") {
                                put("type", "array")
                                putJsonObject("items") { put("type", "string") }
                            }
                            putJsonObject("rows") {
                                put("type", "array")
                                putJsonObject("items") {
                                    put("type", "array")
                                    putJsonObject("items") { put("type", "string") }
                                }
                            }
                        }
                        putJsonArray("required") { add("kind") }
                    }
                }
            }
            putJsonArray("required") {
                add("plain")
                add("parts")
            }
        }

    private fun JsonObjectBuilder.text(
        name: String,
        about: String? = null,
    ) = putJsonObject(name) {
        put("type", "string")
        about?.let { put("description", it) }
    }

    private fun JsonObjectBuilder.oneOf(
        name: String,
        words: List<String>,
    ) = putJsonObject(name) {
        put("type", "string")
        putJsonArray("enum") { words.forEach { add(it) } }
    }

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val parts =
            runCatching { lenient.decodeFromJsonElement<List<CardPart>>(args.getValue("parts")) }
                .getOrElse { throw ToolArgumentException("parts is a list of objects, each with a kind and that kind's own fields") }
        val card = OwnCard(plain = (args["plain"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim(), parts = parts)
        val area = card.button?.takeIf { it.action == "open" }?.area
        val problem = card.problem() ?: "area is one of ${AreaCardTool.AREAS.joinToString()}".takeIf { area != null && area !in AreaCardTool.AREAS }
        problem?.let { throw ToolArgumentException(it) }
        if (currentCoroutineContext()[TaskCalls.Grant] != null) {
            return ToolResult("Nobody is here to see a card. Write it as text in your result instead.", Effect.NO_CHANGE)
        }
        val next = if (card.button == null) "Do not repeat it in words." else "Say one short sentence and end your turn; the user's answer is their next message."
        return ToolResult("${card.line()}\nThe card stands under your reply. $next", Effect.NO_CHANGE)
    }

    private companion object {
        /** Models write a figure or a percent now as a number, now as a word. */
        val lenient =
            Json {
                ignoreUnknownKeys = true
                isLenient = true
                coerceInputValues = true
            }
    }
}
