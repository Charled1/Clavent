package dev.clavent.health

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.navpaths.ScreenView
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.screen.ScreenSeries
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

fun watchTools(
    desk: WatchDesk,
    walk: WatchWalk,
    /** The app's name as the phone shows it; it becomes the source of its readings. */
    appName: (String) -> String?,
    approvalTitle: () -> String,
): List<PhoneTool> = listOf(WatchTool(desk, walk, appName, approvalTitle))

const val WATCH_TOOL = "health_watch"

/** The agent shows the phone once where the watch's app keeps its numbers; from then on the phone reads them alone. */
private class WatchTool(
    private val desk: WatchDesk,
    private val walk: WatchWalk,
    private val appName: (String) -> String?,
    private val approvalTitle: () -> String,
) : SimpleTool(
        WATCH_TOOL,
        "health",
        Risk.WRITE,
        "Reads the numbers of the user's watch from the watch's own app, whichever that is. action: \"status\"; \"read\" walks the " +
            "learned way on the phone and writes the new values to Health, without showing them to you; \"learn\" teaches or replaces the way; " +
            "\"forget\" drops it. To learn: ask which app the watch uses if you do not know, open it and look with screen_read, then call " +
            "learn once with steps: the first is open, then tap/scroll/wait/key back as in screen_do (name targets by visible text or " +
            "#view-id, never by element id), and a step \"look\" for every value: metric, label = a fixed text near it that stands once " +
            "on that screen (its heading), value = the number exactly as shown now, time = the time shown next to it, if there is one. " +
            "Never press a button that starts a measurement or changes a setting. The phone walks it at once and keeps it only when " +
            "every look finds its value. Needs the user's permission from Health > Reading my watch. In a scheduled task also allow " +
            "app_open, screen_tap, screen_scroll and screen_key.",
        {
            string("action", "What to do", required = true, enum = ACTIONS)
            objectArray("steps", "learn: the way in order, at most ${ScreenSeries.MAX_STEPS} steps") {
                string("action", "What to do", required = true, enum = MOVES + LOOK)
                string("app", "open: app name or package")
                string("target", "tap, scroll, wait: visible text or #view-id")
                string("direction", "scroll: down shows content further down", enum = ScreenSeries.DIRECTIONS)
                string("key", "key: back", enum = listOf("back"))
                string("expect", "Text that must be on screen after this step")
                integer("timeoutMs", "How long to wait for target or expect")
                string("metric", "look: which measurement", enum = HealthMetric.KEYS)
                string("label", "look: a fixed text near the value, once on that screen")
                string("value", "look: the value exactly as the screen shows it now")
                string("time", "look: the time of that value as the screen shows it; leave out when there is none")
            }
        },
        needsUnlock = true,
    ) {
    override suspend fun run(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val action = args.reqOneOf("action", ACTIONS)
        if (action == "status") return ToolResult(status(), Effect.NO_CHANGE)
        if (action == "forget") {
            if (desk.state().path == null) return ToolResult("Nothing is learned. " + status(), Effect.NO_CHANGE)
            desk.forget()
            return ToolResult("The way is forgotten; the readings stay. " + status(), Effect.CHANGED)
        }
        if (!desk.state().allowed) {
            return ToolResult(
                "NOT_ALLOWED: the user has not let you look at the watch's app yet. Tell them that you will see its numbers while you learn, " +
                    "and that the permission is a button under Health > Reading my watch. Nothing was opened.",
                Effect.NEEDS_USER,
            )
        }
        return if (action == "learn") learn(args, ctx) else read(ctx)
    }

    private suspend fun carded() = currentCoroutineContext()[TaskCalls.CardApproved]?.isApproved() == true

    private suspend fun learn(
        args: Args,
        ctx: ToolContext,
    ): ToolResult {
        val steps = parse(args)
        val spots = arrayOfNulls<WatchSpot>(steps.size)
        val values = arrayOfNulls<WatchValue>(steps.size)
        val end =
            walk.go(steps.map { it.move }, carded()) { i, v ->
                val e = steps[i].example!!
                val now = desk.clock()
                WatchEye.learn(v.nodes, e.metric, e.label, e.value, e.time, now, desk.zone).fold(
                    { spot ->
                        spots[i] = spot
                        val seen = WatchEye.look(v.nodes, spot, now, desk.zone)
                        values[i] = WatchValue(e.metric, seen.reading!!, seen.takenAt)
                        null
                    },
                    { it.message ?: "it does not fit" },
                )
            }
        if (end.at != null || end.pkg == null) {
            return ToolResult("Not learned, nothing kept: step ${end.at ?: 1}: ${end.why}. Read the screen again and send the whole way once more.", Effect.FAILED)
        }
        val path = WatchPath(appName(end.pkg) ?: end.pkg, end.pkg, steps.mapIndexed { i, s -> WatchStep(s.move, spots[i]) })
        desk.learned(path)
        val got = values.filterNotNull()
        desk.keep(path.name, got) { ask(ctx, it) }
        val timeless = got.filter { it.takenAt == null }.map { it.metric.key }
        val note = if (timeless.isEmpty()) "" else " No time is shown for ${timeless.joinToString()}; the phone never takes those for a reading of this moment."
        return ToolResult("Learned: ${got.joinToString { it.metric.key }}. From now on \"read\" does it without you.$note " + status(), Effect.CHANGED)
    }

    private suspend fun read(ctx: ToolContext): ToolResult {
        val path = desk.state().path ?: return ToolResult("Nothing is learned yet; use learn. " + status(), Effect.FAILED)
        val got = mutableListOf<WatchValue>()
        val empty = mutableListOf<String>()
        val since = LongArray(path.steps.size)
        val end =
            walk.go(path.steps.map { it.move }, carded()) { i, v ->
                val spot = path.steps[i].spot!!
                val seen = WatchEye.look(v.nodes, spot, desk.clock(), desk.zone)
                val metric = HealthMetric.byKey(spot.metric)
                since[i]++
                when {
                    !seen.label || metric == null -> "\"${spot.label}\" is not there"
                    // The number may still be on its way from the watch; after some looks there simply is none.
                    seen.reading == null && since[i] < LOOKS -> "no value yet"
                    seen.reading == null -> null.also { empty += spot.metric }
                    spot.time != null && seen.takenAt == null && since[i] < LOOKS -> "no time yet"
                    else -> null.also { got += WatchValue(metric, seen.reading, seen.takenAt) }
                }
            }
        val fresh = desk.keep(path.name, got, whole = end.at == null) { ask(ctx, it) }
        if (end.at != null) {
            if (!end.refused) desk.lost()
            val again = if (end.refused) "The step needs the user." else "The screens changed: offer to learn the way again."
            return ToolResult("Stopped at step ${end.at}: ${end.why}. $again " + said(fresh, empty), if (fresh.isEmpty()) Effect.FAILED else Effect.CHANGED)
        }
        return ToolResult(said(fresh, empty), if (fresh.isEmpty()) Effect.NO_CHANGE else Effect.CHANGED)
    }

    private fun said(
        fresh: List<HealthMetric>,
        empty: List<String>,
    ) = (if (fresh.isEmpty()) "No new value." else "New values written: ${fresh.joinToString { it.key }}. You do not see the numbers.") +
        if (empty.isEmpty()) "" else " The app shows none for ${empty.joinToString()}."

    private suspend fun ask(
        ctx: ToolContext,
        v: WatchValue,
    ) = ctx.requestApproval(approvalTitle(), "${v.metric.key} ${HealthFormat.reading(v.metric, v.reading)}")

    private class Example(
        val metric: HealthMetric,
        val label: String,
        val value: String,
        val time: String?,
    )

    private class Step(
        val move: JsonObject?,
        val example: Example?,
    )

    /** Checks the whole way before anything is opened. */
    private fun parse(args: Args): List<Step> {
        val raw = args.jsonArray("steps").orEmpty().map { it as? JsonObject ?: throw ToolArgumentException("every step must be an object") }
        if (raw.isEmpty() || raw.size > ScreenSeries.MAX_STEPS) throw ToolArgumentException("steps must hold 1 to ${ScreenSeries.MAX_STEPS} steps")
        val steps =
            raw.mapIndexed { i, o ->
                val s = Args(o, FIELDS)
                val action = s.reqOneOf("action", MOVES + LOOK)
                if (action != LOOK) {
                    if (s.str("key") !in listOf(null, "back")) throw ToolArgumentException("step ${i + 1}: key can only be back")
                    Step(o, null)
                } else {
                    val metric = HealthMetric.byKey(s.reqStr("metric")) ?: throw ToolArgumentException("step ${i + 1}: unknown metric")
                    if (!desk.wants(metric)) throw ToolArgumentException("step ${i + 1}: the user does not track ${metric.key}; leave it out")
                    Step(null, Example(metric, s.reqStr("label"), s.reqStr("value"), s.str("time")))
                }
            }
        ScreenSeries.parse(buildJsonObject { put("steps", JsonArray(steps.mapNotNull { it.move })) })
        if ((steps.first().move?.get("action") as? kotlinx.serialization.json.JsonPrimitive)?.content != "open") throw ToolArgumentException("the first step must open the watch's app")
        if (steps.none { it.example != null }) throw ToolArgumentException("there is no look step, so nothing would be read")
        return steps
    }

    private fun status(): String {
        val m = desk.state()
        val path = m.path
        return when {
            !m.allowed -> "Reading the watch is off; only the user can switch it on, under Health > Reading my watch."
            path == null -> "Allowed; no way is learned yet."
            else ->
                "Learned in ${path.name}: ${m.metrics.joinToString { it.key }}. " +
                    if (m.lost) "Its screens changed; it must be learned again." else m.readAt?.let { "Last read ${(desk.clock() - it) / MINUTE_MS} minutes ago." } ?: "Not read yet."
        }
    }

    private companion object {
        const val LOOK = "look"
        const val LOOKS = 8L
        val ACTIONS = listOf("status", "read", "learn", "forget")
        val MOVES = listOf("open", "tap", "scroll", "wait", "key")
        val FIELDS = setOf("action", "app", "target", "direction", "key", "expect", "timeoutMs", "metric", "label", "value", "time")
    }
}
