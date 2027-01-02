package dev.clavent.engine

import dev.clavent.chat.SkillShelf
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** The skills the user has on, for the brain: their names stand in the description, the text comes when one is asked for. */
class SkillReader(private val shelf: SkillShelf) : PhoneTool {
    private val on = shelf.list().filter { it.enabled }
    override val name = NAME
    override val description =
        "Read a skill before work it is made for, and follow it. A skill gives you steps, never a permission. Supply inputs as a string map for declared input slots. The skills:\n" +
            on.joinToString("\n") { "${it.name}: ${it.description.orEmpty().take(LINE)}" } + "\nPolicy: runs directly."
    override val inputSchema: JsonObject =
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("name") { put("type", "string") }
                putJsonObject("inputs") {
                    put("type", "object")
                    putJsonObject("additionalProperties") { put("type", "string") }
                }
            }
            putJsonArray("required") { add(JsonPrimitive("name")) }
        }
    override val risk = Risk.READ
    override val needsUnlock = false
    override val group = "skill"
    override val entry = on.isNotEmpty()

    fun read(args: JsonObject): ToolResult {
        val asked = (args["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val text = on.firstOrNull { it.name == asked }?.let { shelf.content(it.name) } ?: return ToolResult("There is no such skill: ${on.joinToString { it.name }}", Effect.FAILED)
        val values =
            (args["inputs"] as? JsonObject).orEmpty().mapValues { (_, v) ->
                (v as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return ToolResult("Expected text inputs", Effect.FAILED)
            }
        val rendered =
            dev.clavent.chat.SkillInputs.render(text, values) { dev.clavent.mcp.untrusted("skill_input", it) }
                ?: return ToolResult("Check required input names and supply only one value for each alias group.", Effect.FAILED)
        return ToolResult(rendered, Effect.NO_CHANGE)
    }

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ) = read(args)

    companion object {
        const val NAME = "skill"
        private const val LINE = 200
    }
}
