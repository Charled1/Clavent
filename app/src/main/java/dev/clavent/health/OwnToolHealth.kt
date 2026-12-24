package dev.clavent.health

import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.tools.own.OwnShelf
import dev.clavent.tools.own.OwnToolStore
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/**
 * The doors to the agent's own tools with health numbers kept behind the user's switch (ADR-0100, ADR-0109). A tool may
 * read health on the phone whatever the switch says; what its code answers is then not passed on to the model.
 */
fun healthKeptOnPhone(
    tools: List<PhoneTool>,
    store: OwnToolStore,
    modelMayRead: () -> Boolean,
): List<PhoneTool> =
    tools.map { tool ->
        when (tool.name) {
            "own_tool_call" -> KeptAnswer(tool, store, modelMayRead)
            "own_tool_list" -> KeptReasons(tool, store, modelMayRead)
            else -> tool
        }
    }

/** Any version counts: the last jobs of an earlier one are still on the shelf. */
private fun OwnShelf.readsHealth() = (listOfNotNull(live, waiting) + older).any { it.may.any(HealthShare::reads) }

private class KeptAnswer(
    private val tool: PhoneTool,
    private val store: OwnToolStore,
    private val modelMayRead: () -> Boolean,
) : PhoneTool by tool {
    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val id = (args["id"] as? JsonPrimitive)?.contentOrNull.orEmpty()

        fun health() = store.find(id)?.readsHealth() == true
        // Asked on both sides of the run: the user may approve or remove a version while it goes.
        val before = health()
        val result = tool.execute(args, ctx)
        val closed = (before || health()) && !modelMayRead() && !HealthShare.staysHere()
        // What the code said is inside the wrapper (rule 3); the line above it names the tool and what it wrote.
        return if (closed) result.copy(text = result.text.replace(CODE_SAID) { HealthShare.KEPT }) else result
    }

    private companion object {
        val CODE_SAID = Regex("<untrusted[^>]*>.*?</untrusted>", RegexOption.DOT_MATCHES_ALL)
    }
}

private class KeptReasons(
    private val tool: PhoneTool,
    private val store: OwnToolStore,
    private val modelMayRead: () -> Boolean,
) : PhoneTool by tool {
    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val result = tool.execute(args, ctx)
        if (modelMayRead() || HealthShare.staysHere()) return result
        val reasons =
            store.all().filter { it.readsHealth() }.flatMap { it.runs }
                .map { shown(it.why) }.filter { it.isNotBlank() }.distinct()
        val longestFirst = reasons.sortedByDescending { it.length }
        val text = longestFirst.fold(result.text) { text, why -> text.replace(FAILED + why, FAILED + KEPT) }
        return result.copy(text = text)
    }

    /** The reason as the list prints it, with the wrapper's own escapes. */
    private fun shown(why: String) = untrusted("x", why).substringAfter('\n').substringBeforeLast('\n')

    private companion object {
        const val FAILED = "last one failed: "
        const val KEPT = "the reason stays on the phone with the user's health numbers"
    }
}
