package dev.clavent.navpaths

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.screen.ScreenTapPolicy
import dev.clavent.tools.screen.UiNode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What the replayer sees of the screen: the foreground app, its elements and their e-ids of this read. */
data class ScreenView(val pkg: String?, val nodes: List<UiNode>, val ids: List<String>)

enum class StopReason { TYPING, END, SCREEN_DIFFERS, NEEDS_APPROVAL, STEP_FAILED, LIMIT }

data class ReplayOutcome(val done: Int, val total: Int, val stop: StopReason, val labels: List<String>)

/**
 * Replays a saved route through the phone tools (spec 2026-11-27-nav-paths-design §5.3). Every step goes through
 * [call] (McpHandler.call), so the policy sees it like any model call. It stops, never guesses: a missing or
 * ambiguous element, another app, a tap that needs approval, a step without effect, or a limit hands over to the model.
 */
class NavReplayer(
    private val read: suspend () -> ScreenView?,
    private val call: suspend (String, JsonObject) -> ToolResult,
    private val needsApproval: (UiNode) -> Boolean = { ScreenTapPolicy.needsApproval(it, emptyList(), null, false) },
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun replay(path: NavPath): ReplayOutcome {
        val started = now()
        val labels = mutableListOf<String>()
        var done = 0

        fun out(stop: StopReason) = ReplayOutcome(done, path.steps.size, stop, labels.toList())
        for (step in path.steps) {
            if (step.kind == StepKind.TYPE) return out(StopReason.TYPING)
            if (done >= MAX_REPLAY_STEPS || now() - started >= REPLAY_TIMEOUT_MS) return out(StopReason.LIMIT)
            val stop =
                run(step) ?: run {
                    done++
                    step.target?.let { t -> (t.label ?: t.viewId?.substringAfter(":id/"))?.let(labels::add) }
                    null
                }
            if (stop != null) return out(stop)
        }
        return out(StopReason.END)
    }

    /** Runs one step; null when it went through. */
    private suspend fun run(step: NavStep): StopReason? {
        if (step.kind == StepKind.LAUNCH) {
            val r = call("app_open", buildJsonObject { put("package", step.pkg) })
            if (r.effect == Effect.FAILED || r.effect == Effect.UNKNOWN || r.effect == Effect.NEEDS_USER) return StopReason.STEP_FAILED
            return if (read()?.pkg == step.pkg) null else StopReason.SCREEN_DIFFERS
        }
        val v = read() ?: return StopReason.SCREEN_DIFFERS
        if (v.pkg != step.pkg) return StopReason.SCREEN_DIFFERS
        if (step.beforeScreen != null && step.beforeScreen != screenKey(v.nodes)) return StopReason.SCREEN_DIFFERS
        val id: String? =
            step.target?.let { t ->
                val hits = v.nodes.indices.filter { t.matches(v.nodes[it]) }
                if (hits.size != 1) return StopReason.SCREEN_DIFFERS
                val i = hits.single()
                if ((step.kind == StepKind.TAP || step.kind == StepKind.LONG_TAP) && needsApproval(v.nodes[i])) {
                    return StopReason.NEEDS_APPROVAL
                }
                v.ids[i]
            }
        val args =
            when (step.kind) {
                StepKind.TAP, StepKind.LONG_TAP ->
                    buildJsonObject {
                        put("node", id ?: return StopReason.SCREEN_DIFFERS)
                        if (step.kind == StepKind.LONG_TAP) put("long", true)
                    }
                StepKind.SCROLL ->
                    buildJsonObject {
                        put("direction", step.direction ?: return StopReason.STEP_FAILED)
                        id?.let { put("node", it) }
                    }
                StepKind.KEY -> buildJsonObject { put("key", step.key ?: return StopReason.STEP_FAILED) }
                StepKind.LAUNCH, StepKind.TYPE -> return StopReason.STEP_FAILED
            }
        val name =
            when (step.kind) {
                StepKind.SCROLL -> "screen_scroll"
                StepKind.KEY -> "screen_key"
                else -> "screen_tap"
            }
        val r = call(name, args)
        return if (r.effect in setOf(Effect.FAILED, Effect.UNKNOWN, Effect.NEEDS_USER, Effect.NO_CHANGE)) StopReason.STEP_FAILED else null
    }

    companion object {
        const val MAX_REPLAY_STEPS = 20
        const val REPLAY_TIMEOUT_MS = 30_000L
    }
}

/** The note in front of the user's message telling the main model what was replayed; null when nothing was. */
fun handoverPrefix(
    o: ReplayOutcome,
    appLabel: String,
): String? {
    if (o.done == 0) return null
    val reason =
        when (o.stop) {
            StopReason.TYPING -> "typing step"
            StopReason.END -> ""
            StopReason.SCREEN_DIFFERS -> "the screen differed"
            StopReason.NEEDS_APPROVAL -> "the next tap needs the user's approval"
            StopReason.STEP_FAILED -> "a step had no effect"
            StopReason.LIMIT -> "the step limit"
        }
    val did = "[Clavent already did these steps for this message, from a saved route: ${o.labels.joinToString(" › ")}"
    // Device 2026-12-22: told only to "continue from this screen", the model did a finished route all over again.
    return if (o.stop == StopReason.END) {
        "$did (all ${o.done} steps).\nThe phone now shows $appLabel. They took effect: do not do them again. " +
            "Read the screen once and answer from it, or do only what the message asks beyond these steps. " +
            "Repeat a step only when its result is needed and no longer on screen.]\n"
    } else {
        "$did (${o.done} of ${o.total} steps). Stopped: $reason.\n" +
            "The phone now shows $appLabel. They took effect: do not do them again. Read this screen and go on from it.]\n"
    }
}
