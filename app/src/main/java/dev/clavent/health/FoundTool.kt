package dev.clavent.health

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.untrusted
import dev.clavent.signal.Stats
import dev.clavent.signal.Twice
import kotlin.math.roundToInt

/** ADR-0113 slice 6: the agent reads what the phone found; it can neither find something itself nor lower a limit. */
class FoundTool(
    private val finder: HealthFinder,
    private val modelMayRead: () -> Boolean,
) : SimpleTool(
        "health_found",
        "health",
        Risk.WRITE,
        "What the phone itself found in the user's health records with two separate tests: pairs that go together (sleep, steps, " +
            "stress, water, blood pressure, pulse) and levels that moved. action \"list\" (default) gives them, what is still " +
            "unknown and how many days are missing; \"hide\" with key when the user does not want to see one again; \"show\" " +
            "brings it back. Never claim a link that is not in the list, never say one causes the other, give no diagnosis or " +
            "treatment advice.",
        {
            string("action", "list, hide or show; default list", enum = listOf("list", "hide", "show"))
            string("key", "The pair, as the list names it, e.g. \"sleep>blood_pressure\"")
        },
    ) {
    override suspend fun run(args: Args): ToolResult {
        val action = args.str("action") ?: "list"
        if (action == "list") return if (HealthShare.closed(modelMayRead)) ToolResult(HealthShare.KEPT, Effect.FAILED) else list()
        val key = args.str("key")?.trim().orEmpty()
        val known = Twice.PAIRS.any { it.key == key } || key.removePrefix("move:") in HealthFinder.METRICS.map { it.key }
        if (!known) return ToolResult("key must be one of ${Twice.PAIRS.joinToString { it.key }}, or move:<metric>.", Effect.FAILED)
        if (action == "hide") finder.hide(key) else finder.show(key)
        return ToolResult(if (action == "hide") "Hidden: $key. Say so; action show brings it back." else "Shown again when the records still say it: $key.", Effect.CHANGED)
    }

    private suspend fun list(): ToolResult {
        val s = finder.state()
        val lines =
            s.links.map { l ->
                "${l.pairing.key}: ${l.days.size} days; ${l.pairing.effect} median ${l.low.middle()} after a low ${l.pairing.cause}, " +
                    "${l.high.middle()} after a high one (split at ${l.middle.roundToInt()})"
            } +
                s.moves.map { "move:${it.key}: was ${it.before.roundToInt()}, now ${it.after.roundToInt()}" } +
                s.waiting.map { "${it.key}: looks like something, not confirmed; do not tell a direction" } +
                s.few.map { (p, n) -> "${p.key}: unknown, $n common days of ${Twice.MIN_DAYS}" } +
                s.nothing.map { (p, n) -> "${p.key}: looked at $n days, nothing found" }
        return ToolResult(untrusted("health", lines.ifEmpty { listOf("nothing tracked yet") }.joinToString("\n")), Effect.NO_CHANGE)
    }

    private fun List<Double>.middle() = Stats.median(this).roundToInt()
}

fun foundTools(
    finder: HealthFinder,
    modelMayRead: () -> Boolean,
): List<PhoneTool> = listOf(FoundTool(finder, modelMayRead))
