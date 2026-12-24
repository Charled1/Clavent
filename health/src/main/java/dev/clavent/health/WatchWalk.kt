package dev.clavent.health

import dev.clavent.mcp.ToolResult
import dev.clavent.navpaths.ScreenView
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.screen.ScreenSeries
import dev.clavent.tools.screen.SeriesStop
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** How a walk ended. [at]: the step it stopped at, counted from 1; [why] is for the model and holds no value. */
data class WatchWalked(
    val pkg: String?,
    val at: Int? = null,
    val why: String = "",
    /** The step was refused by the user or needs a card: the way itself may still be right. */
    val refused: Boolean = false,
)

/**
 * Walks a way through the watch's app: every move is a step of `screen_do` (ADR-0097), so each meets the policy like a
 * call of its own, and every look reads the screen on the phone. What the screen says goes to nobody but [look].
 */
class WatchWalk(
    private val read: suspend () -> ScreenView?,
    private val call: suspend (String, JsonObject) -> ToolResult,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
    private val pause: suspend (Long) -> Unit = { delay(it) },
) {
    /** [carded]: the user saw the whole way on a card. [look] answers null when it is done, else why it is not. */
    suspend fun go(
        steps: List<JsonObject?>,
        carded: Boolean,
        look: suspend (Int, ScreenView) -> String?,
    ): WatchWalked {
        var pkg: String? = null
        var i = 0
        while (i < steps.size) {
            val moves = steps.drop(i).takeWhile { it != null }.filterNotNull()
            if (moves.isNotEmpty()) {
                // No app is named: outside a card the series may only do what needs no question of its own.
                val allowed = TaskCalls.Series(pkg = "", carded = carded)
                val parsed = ScreenSeries.parse(buildJsonObject { put("steps", JsonArray(moves)) })
                val o = withContext(allowed) { ScreenSeries(read, call, now, pause).run(parsed, allowed) }
                if (o.stop != SeriesStop.DONE) {
                    return WatchWalked(pkg, i + o.done + 1, o.reason.substringBefore('\n'), o.stop == SeriesStop.NEEDS_CARD || o.stop == SeriesStop.NEEDS_USER)
                }
                i += moves.size
                if (pkg == null) pkg = read()?.pkg
                continue
            }
            val from = now()
            while (true) {
                val v = read()
                val why = if (v == null || v.pkg != pkg) "another app is in front" else look(i, v)
                if (why == null) break
                if (now() - from >= PATIENCE_MS) return WatchWalked(pkg, i + 1, why)
                pause(POLL_MS)
            }
            i++
        }
        return WatchWalked(pkg)
    }

    companion object {
        /** A page of a watch app is often filled from the watch itself. */
        const val PATIENCE_MS = 5_000L
        private const val POLL_MS = 250L
    }
}
