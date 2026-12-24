package dev.clavent.tools.automation

import dev.clavent.chat.SkillLibrary
import dev.clavent.chat.SkillLibraryState
import dev.clavent.chat.SkillSource
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.ToolRisks
import dev.clavent.mcp.schema
import dev.clavent.mcp.untrusted
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import java.io.File

/**
 * The skill library for the agent: installed skills (enabled or disabled) and drafts awaiting the user's
 * review, each with its source, the tools it names and the highest risk among them. Read-only; enabling
 * a skill stays the user's tap in Settings, and a draft naming an unregistered tool cannot be enabled.
 */
class SkillListTool(
    private val filesDir: File,
    private val riskOf: (String) -> Risk? = { ToolRisks.riskOf(it) },
) : PhoneTool {
    private val built = schema {}

    override val name = "skill_list"
    override val description =
        """
        List the skill library: installed skills (enabled/disabled) and drafts waiting for the user to review
        them in Settings, each with its source (bundled/imported/proposed), the phone tools it names, and its
        highest tool risk. A skill naming an unregistered tool is marked blocked and cannot be enabled.
        Policy: read runs directly.
        """.trimIndent()
    override val inputSchema: JsonObject = built.first
    override val risk = Risk.READ
    override val needsUnlock = false
    override val group = "automation"

    override fun summarize(args: JsonObject): String = "skill_list"

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult =
        withContext(Dispatchers.IO) {
            val items = SkillLibrary.items(filesDir, riskOf)
            if (items.isEmpty()) return@withContext ToolResult("No skills yet.", Effect.NO_CHANGE)
            val lines =
                items.joinToString("\n") { item ->
                    val state =
                        when (item.state) {
                            SkillLibraryState.ENABLED -> "enabled"
                            SkillLibraryState.DISABLED -> "disabled"
                            SkillLibraryState.DRAFT -> "draft"
                        }
                    val source =
                        when (item.source) {
                            SkillSource.BUNDLED -> "bundled"
                            SkillSource.IMPORTED -> "imported"
                            SkillSource.PROPOSED -> "proposed"
                            SkillSource.UNKNOWN -> "unknown"
                        }
                    val tools = item.tools.joinToString(",") { it.name }.ifEmpty { "-" }
                    val unknown = item.unknownTools.joinToString(",")
                    val blocked = if (item.canEnable) "" else " | blocked: unknown tool(s) $unknown"
                    "${item.name} | $state | $source | risk=${item.risk.name} | " +
                        "tools=$tools | ${item.description}$blocked"
                }
            ToolResult(untrusted("skill-library", lines), Effect.NO_CHANGE)
        }
}
