package dev.clavent.tools.approve

import dev.clavent.tools.R
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.describeClaudeTool
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

/**
 * Claude Code's `--permission-prompt-tool` for the chat session: its permission questions become phone approvals.
 * Called by the Claude Code CLI itself, not chosen by the model.
 *
 * - phone tools (`mcp__phone__*`) are allowed here: phone-mcp's own policy and hardline still run on every call;
 * - read-only built-ins are allowed;
 * - everything else (Bash, Edit, Write, WebFetch, other MCP servers…) is asked on the phone.
 */
class ApproveTool(
    /** Resolves localized titles (D1): (resource, optional format argument). Production passes context.getString. */
    private val strings: (Int, String?) -> String,
) : PhoneTool {
    override val name = "approve"
    override val description =
        "Permission prompt for the Clavent chat session (used by Claude Code, not by the model).\n" +
            "Policy: internal."
    override val inputSchema =
        buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("tool_name") { put("type", "string") }
                putJsonObject("input") { put("type", "object") }
                putJsonObject("tool_use_id") { put("type", "string") }
            }
            put("required", kotlinx.serialization.json.JsonArray(listOf(JsonPrimitive("tool_name"), JsonPrimitive("input"))))
        }
    override val risk = Risk.READ
    override val needsUnlock = false
    override val group = "internal"

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val tool = (args["tool_name"] as? JsonPrimitive)?.contentOrNull ?: "?"
        val input = args["input"] as? JsonObject ?: JsonObject(emptyMap())
        val allowed =
            when {
                tool.startsWith("mcp__phone__") -> true
                tool in READ_ONLY -> true
                else -> ctx.requestApproval(titleFor(tool), describe(tool, input))
            }
        // Claude Code parses this text as JSON: it must be exactly the decision object.
        return ToolResult(decision(allowed, input).toString(), Effect.NO_CHANGE, raw = true)
    }

    /** Localized titles for the approval card (D1); the user reads these, not the model. */
    private fun titleFor(tool: String) = titleRes(tool).let { (res, arg) -> strings(res, arg) }

    companion object {
        /** Card title for a Claude Code tool name: (string resource, optional format argument). Shared with DshApprovals. */
        // Public since the :tools extraction (G2/A1): DshApprovals in :app resolves titles through it.
        fun titleRes(tool: String): Pair<Int, String?> =
            when (tool) {
                "Bash" -> R.string.approve_shell_title to null
                "Edit", "MultiEdit", "Write", "NotebookEdit" -> R.string.approve_edit_title to null
                "WebFetch" -> R.string.approve_web_title to null
                else -> R.string.approve_tool_title to tool
            }

        val READ_ONLY = setOf("Read", "Glob", "Grep", "LS", "TodoWrite", "NotebookRead", "Task", "Agent", "ExitPlanMode")

        fun decision(
            allowed: Boolean,
            input: JsonObject,
        ): JsonElement =
            buildJsonObject {
                if (allowed) {
                    put("behavior", "allow")
                    put("updatedInput", input)
                } else {
                    put("behavior", "deny")
                    put("message", "The user declined this on the phone.")
                }
            }

        fun describe(
            tool: String,
            input: JsonObject,
        ): String = describeClaudeTool(tool, input)
    }
}
