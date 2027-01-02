package dev.clavent.tools.screen

import android.os.SystemClock
import dev.clavent.diag.DiagLog
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.mcp.schema
import dev.clavent.mcp.untrusted
import dev.clavent.navpaths.ScreenView
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.R
import dev.clavent.tools.screen.SeriesStep.Action
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject

/**
 * Several known screen steps in one call (ADR-0097). It acts only through [call], the path every phone tool call
 * takes, so the tool itself holds no power a single step lacks.
 */
class ScreenDoTool(
    private val text: (Int, Array<out Any>) -> String,
    /** The screen as the next step will meet it; null while the accessibility service is off. */
    private val read: suspend () -> ScreenView?,
    private val call: suspend (String, JsonObject) -> ToolResult,
    /** Lets the last step's screen come to rest before it is shown to the model. */
    private val settle: suspend () -> Unit,
    /** The list on screen, for a collect step. */
    private val page: suspend () -> ListPage? = { null },
    private val chain: ScreenChain? = null,
) : PhoneTool {
    override val name = "screen_do"
    override val risk = Risk.WRITE
    override val needsUnlock = true
    override val group = "screen"
    override val description =
        "Do several screen steps in one call, much faster than one tool call per tap. Use it whenever you already know the " +
            "next 2 to ${ScreenSeries.MAX_STEPS} steps, e.g. open an app, tap search, type, tap the result. Each step finds its target on the " +
            "screen as it is then, waiting briefly for it to appear; a tap scrolls the list down to its target by itself, so do not " +
            "add scroll steps to look for something. The series stops at the first surprise (target missing or not " +
            "unique, nothing changed, another app, expect not shown) and returns how many steps ran and the screen now; continue " +
            "from there, never from the start. Plan only as far as you can predict. A step that sends, pays or deletes needs its " +
            "own card: call it on its own with screen_tap or screen_type. For custom-drawn screens (games, maps) use the single tools. " +
            "To count or list what is in a long list (alarms, chats, files, orders), end with collect instead of scrolling and reading yourself.\n" +
            "Policy: may ask once for the whole list; every step passes the same rules as a single call; needs unlock; blocked in " +
            "banking/finance apps."

    override val inputSchema: JsonObject =
        schema {
            objectArray("steps", "1 to ${ScreenSeries.MAX_STEPS} steps, run in order", required = true) {
                string(
                    "action",
                    "What to do; collect (last step only) scrolls the list on screen from top to end and returns every row once; wait without a target waits until the screen is at rest",
                    required = true,
                    enum =
                        Action.entries.map {
                            it.name.lowercase()
                        },
                )
                string("app", "open: app name or package")
                string(
                    "target",
                    "tap, type, scroll, wait: the element's visible text (whole name or whole words), or #view-id for an icon button",
                )
                string("node", "tap, type, scroll: element id from the latest screen_read, only until the app changes")
                string("value", "type: text to enter; replaces the field unless append=true")
                boolean("append", "type: add to the field instead of replacing")
                boolean("submit", "type: press Enter/Search afterwards")
                boolean("long", "tap: long press")
                string("direction", "scroll: down shows content further down", enum = ScreenSeries.DIRECTIONS)
                string("key", "key: system key", enum = ScreenSeries.KEYS)
                string("expect", "Text that must be on screen after this step; the series stops if it does not appear")
                integer("timeoutMs", "How long to wait for the target or expect (default 2500, after open 6000, max 15000)")
            }
        }.first

    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val steps = ScreenSeries.parse(args)
        if (read() == null) return ToolResult(a11yUnavailableText(), Effect.NEEDS_USER)
        val context = currentCoroutineContext()
        val allowed =
            TaskCalls.Series(
                // The app in front when policy looked, not now: the screen may have changed while the card was up.
                pkg = context[TaskCalls.ApprovalScope]?.pkg.orEmpty(),
                carded = context[TaskCalls.CardApproved]?.isApproved() == true,
            )
        val started = SystemClock.elapsedRealtime()
        val took = mutableListOf<Long>()
        val series =
            ScreenSeries(
                read = read,
                call = { name, a ->
                    val from = SystemClock.elapsedRealtime()
                    call(name, a).also { took += SystemClock.elapsedRealtime() - from }
                },
                now = SystemClock::elapsedRealtime,
                pause = { delay(it) },
                page = page,
                chain = chain,
            )
        val outcome = withContext(allowed) { series.run(steps, allowed) }
        DiagLog.log("series", "${outcome.done}/${outcome.total} ${outcome.stop} ${SystemClock.elapsedRealtime() - started} ms, calls $took")
        return result(steps, outcome)
    }

    private suspend fun result(
        steps: List<SeriesStep>,
        o: SeriesOutcome,
    ): ToolResult {
        o.list?.let { return collected(it, o) }
        if (o.done > 0) settle()
        val screen = call("screen_read", JsonObject(emptyMap())).text
        val head =
            buildString {
                append("Ran ${o.done} of ${o.total} steps.")
                if (o.stop != SeriesStop.DONE) {
                    val last = if (o.stop == SeriesStop.NOT_EXPECTED && o.done > 0 && steps[o.done - 1].action != Action.WAIT) o.done else o.done + 1
                    append(" Stopped at step ${last.coerceAtMost(o.total)} (${steps[last.coerceAtMost(o.total) - 1].action.name.lowercase()}): ${o.reason}")
                    if (o.stop == SeriesStop.NEEDS_CARD) append(" Call it on its own with the single screen tool; that shows the card.")
                    append("\nThe steps after it did not run. Continue from the screen below; do not start over.")
                }
            }
        val effect =
            when {
                o.stop == SeriesStop.UNKNOWN -> Effect.UNKNOWN
                o.stop == SeriesStop.NEEDS_USER -> Effect.NEEDS_USER
                o.done > 0 -> Effect.CHANGED
                o.stop == SeriesStop.FAILED -> Effect.FAILED
                else -> Effect.NO_CHANGE
            }
        // Half a series must not be sent again as it is: its first steps already happened.
        val verification = if (o.stop != SeriesStop.DONE && effect == Effect.CHANGED) Verification.UNVERIFIED else null
        return ToolResult("$head\nScreen now — $screen", effect, verification = verification)
    }

    private fun collected(
        list: SeriesList,
        o: SeriesOutcome,
    ): ToolResult {
        val rows = list.rows.mapIndexed { i, r -> "${i + 1}. ${r.take(ROW_CHARS)}" }.joinToString("\n")
        val head =
            when {
                list.complete -> "Ran ${o.done} of ${o.total} steps. The whole list, ${list.rows.size} rows, each once (headings and buttons in the list count as rows):"
                o.stop == SeriesStop.DONE -> "Ran ${o.done} of ${o.total} steps. ${list.rows.size} rows of the list; it is not whole (it goes on, or rows were missed):"
                else -> "The list was left before its end: ${o.reason} ${list.rows.size} rows until then:"
            }
        val effect =
            if (o.stop == SeriesStop.UNKNOWN) {
                Effect.UNKNOWN
            } else if (o.stop == SeriesStop.NEEDS_USER) {
                Effect.NEEDS_USER
            } else {
                Effect.CHANGED
            }
        return ToolResult("$head\n${untrusted("screen", rows)}", effect)
    }

    /** The card lists every step in the order it will run. */
    override fun summarize(args: JsonObject): String =
        try {
            ScreenSeries.parse(args).mapIndexed { i, s -> "${i + 1}. ${line(s)}" }.joinToString("\n")
        } catch (e: ToolArgumentException) {
            "$name: ${e.message}"
        }

    private fun line(s: SeriesStep): String {
        val where = s.target ?: s.node.orEmpty()
        return when (s.action) {
            Action.OPEN -> text(R.string.series_open, arrayOf(s.app.orEmpty()))
            Action.TAP -> text(if (s.long) R.string.series_long_tap else R.string.series_tap, arrayOf(where))
            Action.TYPE -> text(if (s.submit) R.string.series_type_submit else R.string.series_type, arrayOf(s.value.orEmpty()))
            Action.SCROLL -> text(R.string.series_scroll, arrayOf(direction(s.direction)))
            Action.KEY -> text(R.string.series_key, arrayOf(s.key.orEmpty()))
            Action.WAIT -> text(R.string.series_wait, arrayOf(where))
            Action.COLLECT -> text(R.string.series_collect, emptyArray())
        }
    }

    private fun direction(d: String?): String =
        text(
            when (d) {
                "up" -> R.string.series_up
                "left" -> R.string.series_left
                "right" -> R.string.series_right
                else -> R.string.series_down
            },
            emptyArray(),
        )

    private companion object {
        const val ROW_CHARS = 160
    }
}
