package dev.clavent.engine

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** What a new helper may never hold, whatever sentence asked for it: these stay with the main agent and its cards. */
private val NOT_FOR_HELPERS = Regex("(?i)(^|_)(send|pay|order|buy|sell|trade|delete|remove|install|shell|password|unlock|transfer|post|offer)(_|$)|^android_shell$|^futures_|^crew_")

/** Kadro: a new agent out of the user's one sentence. The model fills the card, this keeps it inside its limits. */
fun crewTools(
    store: SubagentTemplateStore,
    /** The tools there are, so a made-up name is refused at once; empty = not known here. */
    known: () -> Set<String> = { emptySet() },
    onChange: () -> Unit = {},
): List<PhoneTool> =
    listOf(
        object : SimpleTool(
            "crew_add",
            "crew",
            Risk.WRITE,
            """
            Adds an agent of the user's own to the crew from their sentence about it. Give it a short name in the user's
            language, the sentence itself as job, clear English instructions and only the few tools that job needs. It cannot
            send, pay, trade, delete or install; it hands such a step back to you. It works from the next message on.
            Policy: may ask.
            """.trimIndent(),
            {
                string("name", "Short name in the user's language", required = true)
                string("job", "The user's own sentence about what it does", required = true)
                string("instructions", "How it works, in English", required = true)
                stringArray("tools", "Exact tool names it may use, at most $MOST_TOOLS", required = true)
            },
        ) {
            override suspend fun run(args: Args): ToolResult {
                val name = args.reqStr("name").trim()
                val tools = args.jsonArray("tools").orEmpty().mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.distinct()
                val refused = tools.filter { NOT_FOR_HELPERS.containsMatchIn(it) }
                val there = known()
                val unknown = if (there.isEmpty()) emptyList() else tools - there - ENGINE_TOOLS
                return when {
                    refused.isNotEmpty() -> failed("A helper never holds ${refused.joinToString()}; leave them out, that step comes back to you.")
                    unknown.isNotEmpty() -> failed("There is no tool named ${unknown.joinToString()}.")
                    tools.isEmpty() || tools.size > MOST_TOOLS -> failed("Give it between 1 and $MOST_TOOLS tools.")
                    Crew.all.any { it.id == SubagentTemplateStore.slugify(name) } -> failed("Somebody on the crew has that name already.")
                    else -> save(name, args.reqStr("job"), args.reqStr("instructions"), tools)
                }
            }

            private fun save(
                name: String,
                job: String,
                instructions: String,
                tools: List<String>,
            ): ToolResult {
                val said = job.replace(Regex("\\s+"), " ").trim().take(SubagentTemplateStore.MAX_DESCRIPTION)
                val def = SubagentTemplateDef(SubagentTemplateStore.slugify(name), name, said, instructions + LIMIT, tools)
                val wrong = store.upsert(def)
                if (wrong != null) return failed("Not saved: ${wrong.name.lowercase()}")
                onChange()
                return ToolResult("$name is on the crew and starts with the next message. The user finds it in Kadro.", Effect.CHANGED)
            }

            private fun failed(why: String) = ToolResult(why, Effect.FAILED)
        },
    )

/** What the engine itself brings: the phone does not list these. */
private val ENGINE_TOOLS = (Crew.all.flatMap { it.tools } + BuiltinSubagentTemplates.list.flatMap { it.allowedTools }).toSet()
private const val MOST_TOOLS = 12
private const val LIMIT = "\n\nWhat others will see, what costs money and what cannot be undone is not yours: hand it back, ready, to the main agent."
