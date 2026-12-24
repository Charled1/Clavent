package dev.clavent.tools.memory

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.memory.Gap
import dev.clavent.memory.GapStanding
import dev.clavent.memory.GapStore
import java.time.Instant
import java.time.ZoneId

/** The agent's view of its book of gaps (ADR-0108). It is written by closing a job with task_abort, not by a tool. */
fun gapTools(
    store: GapStore,
    zone: () -> ZoneId = ZoneId::systemDefault,
): List<PhoneTool> = listOf(GapListTool(store, zone), GapForgetTool(store))

internal class GapListTool(
    private val store: GapStore,
    private val zone: () -> ZoneId,
) : ExplicitMemoryTool(
        "gap_list",
        Risk.READ,
        """
        The user's book of gaps: kinds of work you could not do so far, how often, what is missing, who can close it
        (you with a tool, the user with a permission, an app update, or nobody) and which ways you tried. Read it when the
        user asks what you cannot do or what is missing. The app writes it when you close a job with task_abort and its gap field.
        Policy: read runs directly.
        """.trimIndent(),
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val gaps = store.all()
        val off = if (store.enabled) "" else "\nThe user switched the book off: nothing new is written."
        if (gaps.isEmpty()) return ToolResult("The book of gaps is empty.$off", Effect.NO_CHANGE)
        return ToolResult(untrusted("gap-book", gaps.joinToString("\n") { row(it) }) + off, Effect.NO_CHANGE)
    }

    private fun row(gap: Gap): String {
        val last = Instant.ofEpochMilli(gap.misses.max()).atZone(zone()).toLocalDate()
        val tried = gap.tried.joinToString("; ") { "${it.how} (${it.stop})" }
        return "- ${gap.id}: ${gap.name} | ${say(gap.standing)} | failed ${gap.misses.size}x, last $last | missing: ${gap.missing}" +
            if (tried.isEmpty()) "" else " | tried: $tried"
    }

    private fun say(standing: GapStanding) =
        when (standing) {
            GapStanding.WORKS -> "works now"
            GapStanding.WORKED_ONCE -> "worked the last time"
            GapStanding.NEEDS_TOOL -> "needs a tool of your own"
            GapStanding.NEEDS_APP -> "needs an app update"
            GapStanding.NEEDS_USER -> "needs something from the user"
            GapStanding.NEVER -> "you do not do this"
        }
}

internal class GapForgetTool(private val store: GapStore) :
    ExplicitMemoryTool(
        "gap_forget",
        Risk.WRITE,
        "Delete one entry of the user's book of gaps, only when the user asks for it. The same job failing again starts a new entry.\nPolicy: may ask.",
        { string("id", "Entry id from gap_list", required = true) },
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val id = args.reqStr("id")
        return if (store.forget(id)) {
            ToolResult("Deleted $id from the book of gaps.", Effect.CHANGED)
        } else {
            ToolResult("There is no gap $id; gap_list shows the ids.", Effect.FAILED)
        }
    }
}
