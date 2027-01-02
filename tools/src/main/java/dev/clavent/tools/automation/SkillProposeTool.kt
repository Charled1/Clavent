package dev.clavent.tools.automation

import dev.clavent.chat.SkillDrafts
import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.schema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * E9 (spec 2026-11-28-skill-lifecycle-design): the only way the model writes a skill. It lands as an inert draft;
 * the user previews and activates it in Settings › Connections › Computer and skills › Drafts.
 */
class SkillProposeTool(private val drafts: SkillDrafts) : PhoneTool {
    private val built =
        schema {
            string("name", "Folder name: letters, digits, - and _ only, at most 40", required = true)
            string("description", "One line: when the skill should be used (at most ${SkillDrafts.MAX_DESCRIPTION} characters)", required = true)
            string("body", "The SKILL.md instructions, without front matter (at most ${SkillDrafts.MAX_BODY} characters)", required = true)
        }

    override val name = "skill_propose"
    override val description =
        """
        Propose a new skill (a SKILL.md the engine can load). It is saved as a draft only: it does nothing until the user
        reviews and activates it in Settings › Connections › Computer and skills › Drafts. Writing into skill folders directly is refused.
        A draft with the same name replaces the earlier draft. After proposing, the app shows the user a card in the chat that decides it.
        Policy: runs directly (the draft is inert until the user activates it).
        """.trimIndent()
    override val inputSchema: JsonObject = built.first
    override val risk = Risk.READ
    override val needsUnlock = false
    override val group = "automation"

    override fun summarize(args: JsonObject): String = "skill_propose ${args["name"]}"

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult =
        withContext(Dispatchers.IO) {
            val a = Args(args, built.second)
            val name = a.reqStr("name")
            when (drafts.save(name, a.reqStr("description"), a.reqStr("body"))) {
                SkillDrafts.Saved ->
                    ToolResult(
                        "Draft \"$name\" saved. It is not active: the app shows a card in the chat where the user reads it and says yes or no " +
                            "(also in Settings › Connections › Computer and skills › Drafts). Say in one sentence what it is for and end your turn; " +
                            "once the user says yes you are told to go on.",
                        Effect.CHANGED,
                    )
                SkillDrafts.Rejected.NAME -> ToolResult("Not saved: name must be 1-40 letters, digits, - or _.", Effect.FAILED)
                SkillDrafts.Rejected.DESCRIPTION -> ToolResult("Not saved: description must be one non-empty line of at most ${SkillDrafts.MAX_DESCRIPTION} characters.", Effect.FAILED)
                SkillDrafts.Rejected.BODY -> ToolResult("Not saved: body must be non-empty and at most ${SkillDrafts.MAX_BODY} characters.", Effect.FAILED)
            }
        }
}
