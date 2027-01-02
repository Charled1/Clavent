package dev.clavent.tools.area

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * Puts an area's card under the reply. The phone draws it from its own records, so the model is told only that it stands
 * there: it hears no figure it could retell wrongly.
 */
class AreaCardTool : PhoneTool {
    override val name = NAME
    override val description =
        """
        Shows the user the card of one area of Clavent under your reply; a tap on it opens that area. Use it when the user
        asks how an area stands or wants to go there. The phone fills the card in, and you do not see its figures: say in one
        short sentence that it is on the card and name no figure. When you need figures yourself, use that area's own tools;
        their card comes by itself. After work on the web name what it was for: travel, shopping, news or
        research. Policy: read runs directly.
        """.trimIndent()
    override val risk = Risk.READ
    override val needsUnlock = false
    override val group = "app"
    override val inputSchema =
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("area") {
                    put("type", "string")
                    putJsonArray("enum") { AREAS.forEach { add(it) } }
                }
            }
            putJsonArray("required") { add("area") }
        }

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val area = (args["area"] as? JsonPrimitive)?.contentOrNull?.takeIf { it in AREAS } ?: throw ToolArgumentException("area is one of ${AREAS.joinToString()}")
        return ToolResult(answer(area), Effect.NO_CHANGE)
    }

    companion object {
        const val NAME = "area_card"
        val AREAS =
            listOf(
                "budget", "invest", "futures", "health", "goals", "calendar", "sports", "tasks", "lists", "memory", "miniapps", "opportunity", "social",
                "travel", "shopping", "news", "research", "mail", "docs", "code", "habits", "archive", "browser",
            )
        private val LINE = Regex("""\bAREA_CARD ([a-z]+)\b""")

        fun answer(area: String) = "AREA_CARD $area: the card stands under your reply."

        /** The area a finished step of this tool named. */
        fun read(result: String): String? = LINE.find(result)?.groupValues?.get(1)?.takeIf { it in AREAS }
    }
}
