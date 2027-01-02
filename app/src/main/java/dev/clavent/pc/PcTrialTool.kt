package dev.clavent.pc

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Puts an install from the computer before the same gate as every other act; only the user's own card answers it. */
class PcTrialTool(private val asks: String, override val verb: String) : PhoneTool {
    override val name: String = NAME
    override val description: String = "UI-only (ADR-0149): gates the install of an app the paired computer built. Never offered to the agent."
    override val inputSchema: JsonObject = buildJsonObject { put("type", JsonPrimitive("object")) }
    override val risk: Risk = Risk.WRITE
    override val needsUnlock: Boolean = true
    override val group: String = "system"

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult = ToolResult(text = "An app from the computer installs only from its own page after the user confirms.", effect = Effect.NEEDS_USER)

    override fun summarize(args: JsonObject): String = asks

    companion object {
        const val NAME = "pc_app_trial"
    }
}
