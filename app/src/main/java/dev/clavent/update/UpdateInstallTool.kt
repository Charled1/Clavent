package dev.clavent.update

import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * ADR-0077 §4: the policy identity of the Settings → About install confirm. This tool is deliberately NOT
 * registered in ToolRegistry, so no engine (embedded DSH or legacy) can ever call it; only the About screen
 * passes it to PolicyEngine, wrapped in `TaskCalls.UserOnly` so full approval cannot skip the card.
 * [execute] installs nothing: after PolicyEngine.Allow the UI hands the file to the system installer itself.
 */
class UpdateInstallTool(
    private val versionLabel: String,
) : PhoneTool {
    override val name: String = "app_update_install"
    override val description: String =
        "UI-only (ADR-0077): gates the system installer behind PolicyEngine and a user-only card. " +
            "Never offered to the agent."
    override val inputSchema: JsonObject = buildJsonObject { put("type", JsonPrimitive("object")) }
    override val risk: Risk = Risk.WRITE
    override val needsUnlock: Boolean = false
    override val group: String = "system"
    override val verb: String = "install the Clavent update"

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult =
        ToolResult(
            text = "App updates install only from Settings → About after the user confirms on the phone.",
            effect = Effect.NEEDS_USER,
        )

    override fun summarize(args: JsonObject): String = "Install the verified Clavent $versionLabel update"
}
