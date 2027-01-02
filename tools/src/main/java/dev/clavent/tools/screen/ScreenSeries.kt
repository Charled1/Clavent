package dev.clavent.tools.screen

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import dev.clavent.mcp.untrusted
import dev.clavent.navpaths.ScreenView
import dev.clavent.policy.TaskCalls
import dev.clavent.tools.screen.SeriesStep.Action
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** One step of `screen_do` (ADR-0097), already checked. */
data class SeriesStep(
    val action: Action,
    val target: String? = null,
    val node: String? = null,
    val app: String? = null,
    val value: String? = null,
    val submit: Boolean = false,
    val append: Boolean = false,
    val long: Boolean = false,
    val direction: String? = null,
    val key: String? = null,
    val expect: String? = null,
    val timeoutMs: Int? = null,
) {
    enum class Action { OPEN, TAP, TYPE, SCROLL, KEY, WAIT, COLLECT }
}

enum class SeriesStop {
    /** Every step ran. */
    DONE,
    OTHER_APP,
    NOT_FOUND,
    AMBIGUOUS,
    DISABLED,
    NO_EFFECT,
    NOT_EXPECTED,
    NEEDS_CARD,
    NEEDS_USER,
    FAILED,
    UNKNOWN,
    TIME,
}

data class SeriesOutcome(
    val done: Int,
    val total: Int,
    val stop: SeriesStop,
    /** Why it stopped, for the model; screen text only inside an untrusted wrapper. */
    val reason: String = "",
    /** What a collect step read, also when it had to stop before the end. */
    val list: SeriesList? = null,
)

/**
 * Runs the steps of one `screen_do` call through [call] (McpHandler.call), so each meets the policy like a call of its
 * own. Every step looks for its target on the screen as it is then, and the first surprise ends the series: a wrong
 * tap costs more than one more model turn.
 */
class ScreenSeries(
    private val read: suspend () -> ScreenView?,
    private val call: suspend (String, JsonObject) -> ToolResult,
    private val now: () -> Long,
    private val pause: suspend (Long) -> Unit,
    /** The list on screen as shown now; null when there is none. */
    private val page: suspend () -> ListPage? = { null },
    /** Settles what the names on screen do not; null leaves every doubt to the big model. */
    private val chain: ScreenChain? = null,
) {
    private class Stop(
        val why: SeriesStop,
        val reason: String,
        /** The step itself ran; only what should have followed did not. */
        val ran: Boolean = false,
    )

    /** The app the next step must find itself in; null right after a step that may leave it. */
    private var app: String? = null
    private var firstApp: String? = null
    private var idsValid = true
    private var startedAt = 0L
    private var list: SeriesList? = null

    suspend fun run(
        steps: List<SeriesStep>,
        allowed: TaskCalls.Series,
    ): SeriesOutcome {
        startedAt = now()
        var done = 0
        val first = look() ?: return SeriesOutcome(0, steps.size, SeriesStop.FAILED, "The screen could not be read.")
        // The yes was for this app; it may have changed while a card was up. The shade lies over it, so it is no change.
        if (steps.first().action != Action.OPEN && allowed.pkg.isNotBlank() && first.pkg != allowed.pkg && first.pkg != SYSTEM_UI) {
            return SeriesOutcome(0, steps.size, SeriesStop.OTHER_APP, "Another app is in front than when this was allowed.")
        }
        app = first.pkg
        firstApp = first.pkg
        var previous: SeriesStep? = null
        for (step in steps) {
            val stop = if (outOfTime()) timeUp() else run(step, previous, allowed)
            if (stop == null || stop.ran) done++
            if (stop != null) return SeriesOutcome(done, steps.size, stop.why, stop.reason, list)
            previous = step
        }
        return SeriesOutcome(done, steps.size, SeriesStop.DONE, list = list)
    }

    private suspend fun run(
        step: SeriesStep,
        previous: SeriesStep?,
        allowed: TaskCalls.Series,
    ): Stop? {
        val patience = (step.timeoutMs ?: if (previous?.action == Action.OPEN) AFTER_OPEN_MS else TARGET_MS).toLong()
        if (step.action == Action.WAIT && step.target == null) {
            rest((step.timeoutMs ?: TARGET_MS).toLong())
            return null
        }
        if (step.action == Action.WAIT) {
            val seen = until(patience) { SeriesTarget.shows(step.target.orEmpty(), it.nodes) }
            return if (seen) null else Stop(SeriesStop.NOT_EXPECTED, "What it waited for did not appear.")
        }
        if (step.action == Action.COLLECT) return collect(allowed)
        var id: String? = null
        if (step.action != Action.OPEN) {
            when (val hit = locate(step, patience, previous, allowed)) {
                is Hit.Bad -> return hit.stop
                is Hit.Ok -> id = hit.id
            }
        }
        val (name, args) = toolCall(step, id)
        val before = if (step.action == Action.OPEN && step.expect != null) look()?.pkg else null
        val result = call(name, args)
        val stop = outcome(step, result, allowed, before)
        if (step.action == Action.TAP && result.effect != Effect.NEEDS_USER && !allowed.needsCard) {
            chain?.touched?.invoke(stop == null || stop.why == SeriesStop.FAILED || stop.why == SeriesStop.UNKNOWN)
        }
        return stop
    }

    private suspend fun outcome(
        step: SeriesStep,
        result: ToolResult,
        allowed: TaskCalls.Series,
        /** The app that was in front before this step opened another; its own text must not pass for the new one's. */
        before: String? = null,
    ): Stop? {
        if (result.effect == Effect.SWITCHED_APP) idsValid = false
        refused(result, allowed)?.let { return it }
        val leaves = step.action == Action.OPEN || step.action == Action.KEY
        if (step.action == Action.OPEN && step.app.orEmpty().isPackage() && !until(AFTER_OPEN_MS.toLong(), anyApp = true) { it.pkg == step.app }) {
            return Stop(SeriesStop.NOT_EXPECTED, "The app did not come to the front.", ran = true)
        }
        if (step.expect != null) {
            val patience = (step.timeoutMs ?: if (step.action == Action.OPEN) AFTER_OPEN_MS else TARGET_MS).toLong()
            if (until(patience, anyApp = true) { (it.pkg != before || result.verification == Verification.VERIFIED) && SeriesTarget.shows(step.expect, it.nodes) }) {
                app = null
                return null
            }
            if (result.effect != Effect.NO_CHANGE) return Stop(SeriesStop.NOT_EXPECTED, "What the step should bring did not appear.", ran = true)
        }
        if (result.effect == Effect.NO_CHANGE && step.action != Action.TYPE && step.action != Action.OPEN) {
            return Stop(SeriesStop.NO_EFFECT, "The screen did not change.")
        }
        if (leaves) app = null
        return null
    }

    private fun refused(
        result: ToolResult,
        allowed: TaskCalls.Series,
    ): Stop? =
        when {
            allowed.needsCard -> Stop(SeriesStop.NEEDS_CARD, "This step asks the user on a card of its own, so it did not run.")
            result.effect == Effect.FAILED -> Stop(SeriesStop.FAILED, brief(result))
            result.effect == Effect.NEEDS_USER -> Stop(SeriesStop.NEEDS_USER, brief(result))
            result.effect == Effect.UNKNOWN -> Stop(SeriesStop.UNKNOWN, brief(result))
            else -> null
        }

    /** Reads the whole list on screen: to its top first, then down to its end, each row once. */
    private suspend fun collect(allowed: TaskCalls.Series): Stop? {
        // Rows reach the model from here, so the policy decides about reading this screen as it does for screen_read.
        refused(call("screen_read", JsonObject(emptyMap())), allowed)?.let { return it }
        val here = look()?.pkg
        if (app != null && here != app) return Stop(SeriesStop.OTHER_APP, "Another app came to the front.")
        var shown = awaitList(here) ?: return Stop(SeriesStop.NOT_FOUND, "There is no scrollable list on screen; read the screen instead.")
        val rows = ListRows()
        val from = now()
        var stop: Stop? = null
        var moved = true
        // A chat goes back for years; past a third of the time the rest is read from there and called incomplete.
        while (shown.canBack && moved && now() - from < TOTAL_MS / 3 && !outOfTime()) {
            val r = turn("up", shown, here, allowed)
            stop = r.stop
            moved = r.page != null
            shown = r.page ?: break
        }
        val fromTop = !shown.canBack || !moved
        rows.add(shown)
        moved = stop == null
        while (shown.canForward && moved && rows.size < MAX_ROWS && !outOfTime()) {
            val r = turn("down", shown, here, allowed)
            stop = r.stop
            moved = r.page?.let(rows::add) == true
            shown = r.page ?: break
        }
        list = SeriesList(rows.rows, complete = stop == null && fromTop && !rows.gap && (!shown.canForward || !moved))
        return stop
    }

    /** The next page; no page and no stop when the list did not move, which is its end. */
    private class Turn(val page: ListPage?, val stop: Stop?)

    private suspend fun turn(
        direction: String,
        shown: ListPage,
        pkg: String?,
        allowed: TaskCalls.Series,
    ): Turn {
        // The list moves itself a whole page when its rows have places; otherwise a swipe leaves rows in common to join by.
        val node = if (shown.rows.any { it.index != null }) nodeOf(shown) else null
        val args =
            buildJsonObject {
                put("direction", direction)
                node?.let { put("node", it) }
            }
        val result = call("screen_scroll", args)
        refused(result, allowed)?.let { return Turn(null, it) }
        val page = page()
        return when {
            look()?.pkg != pkg || page != null && page.pkg != pkg -> Turn(null, Stop(SeriesStop.OTHER_APP, "Another app came to the front."))
            result.effect == Effect.NO_CHANGE -> Turn(null, null)
            page == null -> Turn(null, Stop(SeriesStop.NOT_FOUND, "The list left the screen."))
            else -> Turn(page, null)
        }
    }

    private suspend fun nodeOf(p: ListPage): String? =
        look()?.let { v ->
            v.nodes.indexOfFirst { it.scrollable && it.left == p.left && it.top == p.topEdge && it.right == p.right && it.bottom == p.bottomEdge }
                .takeIf { it >= 0 }?.let(v.ids::get)
        }

    /** The step before may still be opening the screen the list is on. */
    private suspend fun awaitList(pkg: String?): ListPage? {
        val from = now()
        while (true) {
            page()?.takeIf { it.pkg == pkg && it.rows.isNotEmpty() }?.let { return it }
            if (now() - from >= TARGET_MS || outOfTime()) return null
            pause(POLL_MS)
        }
    }

    private sealed interface Hit {
        class Ok(val id: String?) : Hit

        class Bad(val stop: Stop) : Hit
    }

    /**
     * Looks for the step's element until it is there, alone and enabled, or [patience] runs out. A tap whose named
     * target stays out of sight scrolls the list down to it: what is below the fold is no surprise.
     */
    private suspend fun locate(
        step: SeriesStep,
        patience: Long,
        previous: SeriesStep?,
        allowed: TaskCalls.Series,
    ): Hit {
        val from = now()
        // A time given for the target says it is still to come, so the list stays where it is until then.
        val seekAfter = step.timeoutMs?.toLong() ?: if (previous?.action == Action.OPEN) SEEK_AFTER_OPEN_MS else SEEK_AFTER_MS
        var pages = 0
        var moved = 0
        var seeking = step.action == Action.TAP && step.target != null
        while (true) {
            val v = look() ?: return Hit.Bad(Stop(SeriesStop.FAILED, "The screen could not be read."))
            if (app != null && v.pkg != app) return Hit.Bad(Stop(SeriesStop.OTHER_APP, "Another app came to the front."))
            val found = find(step, v)
            val hit = if (found is SeriesTarget.Found.One && found.index >= 0) v.nodes[found.index] else null
            if (found is SeriesTarget.Found.One && hit?.enabled != false) {
                app = v.pkg
                return Hit.Ok(if (hit == null) null else v.ids[found.index])
            }
            val waited = now() - from
            if (seeking && found is SeriesTarget.Found.None && waited >= seekAfter && !outOfTime()) {
                val shown = page()?.takeIf { it.pkg == v.pkg && it.canForward }
                val turn = if (shown == null || pages == MAX_SEEK) null else turn("down", shown, v.pkg, allowed)
                turn?.stop?.let { return Hit.Bad(it) }
                seeking = turn?.page != null
                if (seeking) {
                    pages++
                    app = v.pkg
                    continue
                }
            }
            val limit = if (found is SeriesTarget.Found.Many) minOf(patience, AMBIGUOUS_MS) else patience
            if (waited >= limit || outOfTime()) {
                if (hit == null && step.target != null && step.action != Action.SCROLL && !outOfTime()) {
                    when (val pick = chain?.pick(step.target, v, found, ::look)) {
                        is ScreenChain.Pick.Sure -> {
                            app = v.pkg
                            return Hit.Ok(pick.id)
                        }
                        ScreenChain.Pick.Moved ->
                            if (moved++ < MAX_MOVED) {
                                pause(POLL_MS)
                                continue
                            }
                        else -> Unit
                    }
                }
                return Hit.Bad(missing(found, hit != null, v, pages))
            }
            pause(POLL_MS)
        }
    }

    /** Reads the screen; seeing any other app ends the element ids, which are given anew per app. */
    private suspend fun look(): ScreenView? = read()?.also { if (firstApp != null && it.pkg != firstApp) idsValid = false }

    private fun find(
        step: SeriesStep,
        v: ScreenView,
    ): SeriesTarget.Found =
        when {
            step.node != null -> {
                val i = if (idsValid) v.ids.indexOf(step.node) else -1
                if (i >= 0) SeriesTarget.Found.One(i) else SeriesTarget.Found.None
            }
            step.target != null -> SeriesTarget.find(step.target, v.nodes, editableOnly = step.action == Action.TYPE)
            step.action == Action.TYPE -> SeriesTarget.field(v.nodes)
            else -> SeriesTarget.Found.One(-1)
        }

    private fun missing(
        found: SeriesTarget.Found,
        disabled: Boolean,
        v: ScreenView,
        pages: Int,
    ): Stop =
        when {
            disabled -> Stop(SeriesStop.DISABLED, "The target is there but disabled.")
            found is SeriesTarget.Found.Many -> {
                val list = found.indices.take(LISTED).joinToString("\n") { ScreenRender.line(v.ids[it], v.nodes[it]) }
                Stop(SeriesStop.AMBIGUOUS, "More than one element fits; pick one by its id:\n" + untrusted("screen", list))
            }
            !idsValid -> Stop(SeriesStop.NOT_FOUND, "The target is not on screen. Element ids end when the app changes; name the target instead.")
            pages > 0 -> Stop(SeriesStop.NOT_FOUND, "The target did not appear, also after scrolling the list $pages pages down.")
            else -> Stop(SeriesStop.NOT_FOUND, "The target is not on screen.")
        }

    /** Polls until [ok]; reads of another app count only with [anyApp]. */
    private suspend fun until(
        patience: Long,
        anyApp: Boolean = false,
        ok: (ScreenView) -> Boolean,
    ): Boolean {
        val from = now()
        while (true) {
            val v = look()
            if (v != null && (anyApp || app == null || v.pkg == app) && ok(v)) return true
            if (now() - from >= patience || outOfTime()) return false
            pause(POLL_MS)
        }
    }

    /** Waits until the screen has stopped changing; one that never does is no surprise. */
    private suspend fun rest(patience: Long) {
        val from = now()
        var seen = look()
        var since = from
        while (now() - since < REST_MS && now() - from < patience && !outOfTime()) {
            pause(POLL_MS)
            val v = look()
            if (v?.pkg != seen?.pkg || v?.nodes != seen?.nodes) since = now()
            seen = v
        }
    }

    private fun outOfTime() = now() - startedAt >= TOTAL_MS

    private fun timeUp() = Stop(SeriesStop.TIME, "The series reached its ${TOTAL_MS / 1000} s limit.")

    private fun brief(r: ToolResult) = r.text.substringBefore("<untrusted").trim().take(REASON_CHARS)

    private fun toolCall(
        step: SeriesStep,
        id: String?,
    ): Pair<String, JsonObject> =
        when (step.action) {
            Action.OPEN -> "app_open" to buildJsonObject { put(if (step.app.orEmpty().isPackage()) "package" else "name", step.app) }
            Action.TAP ->
                "screen_tap" to
                    buildJsonObject {
                        put("node", id)
                        if (step.long) put("long", true)
                    }
            Action.TYPE ->
                "screen_type" to
                    buildJsonObject {
                        put("text", step.value)
                        put("node", id)
                        if (step.append) put("append", true)
                        if (step.submit) put("submit", true)
                    }
            Action.SCROLL ->
                "screen_scroll" to
                    buildJsonObject {
                        put("direction", step.direction)
                        id?.let { put("node", it) }
                    }
            Action.KEY -> "screen_key" to buildJsonObject { put("key", step.key) }
            Action.WAIT, Action.COLLECT -> error("not a single tool call")
        }

    companion object {
        const val MAX_STEPS = 20
        const val TOTAL_MS = 60_000L
        const val MAX_ROWS = 200

        /** Pages a tap scrolls down to find its target. */
        const val MAX_SEEK = 8

        /** How often a screen may move under a choice before the big model takes over. */
        private const val MAX_MOVED = 2
        private const val TARGET_MS = 2_500
        private const val AFTER_OPEN_MS = 6_000
        private const val AMBIGUOUS_MS = 600L
        private const val SEEK_AFTER_MS = 800L
        private const val SEEK_AFTER_OPEN_MS = 1_500L
        private const val MAX_WAIT_MS = 15_000
        private const val POLL_MS = 100L
        private const val REST_MS = 500L
        private const val LISTED = 6
        private const val REASON_CHARS = 400
        private const val SYSTEM_UI = "com.android.systemui"

        val DIRECTIONS = listOf("up", "down", "left", "right")

        /** Locking the screen ends any series, so it is not a step. */
        val KEYS = listOf("back", "home", "recents", "notifications", "quick_settings")

        private val PACKAGE = Regex("""[A-Za-z]\w*(\.[A-Za-z]\w*)+""")

        private fun String.isPackage() = PACKAGE.matches(this)

        private val WHERE = setOf("target", "node")
        private val AFTER = setOf("expect", "timeoutMs")
        private val FIELDS =
            mapOf(
                Action.OPEN to setOf("app") + AFTER,
                Action.TAP to WHERE + AFTER + "long",
                Action.TYPE to WHERE + AFTER + setOf("value", "submit", "append"),
                Action.SCROLL to WHERE + AFTER + "direction",
                Action.KEY to AFTER + "key",
                Action.WAIT to setOf("target", "timeoutMs"),
                Action.COLLECT to emptySet(),
            )

        /** Checks the whole list before anything runs. */
        fun parse(args: JsonObject): List<SeriesStep> {
            val raw = Args(args, setOf("steps")).jsonArray("steps") ?: JsonArray(emptyList())
            if (raw.isEmpty() || raw.size > MAX_STEPS) throw ToolArgumentException("steps must hold 1 to $MAX_STEPS steps")
            val steps =
                raw.mapIndexed { i, el ->
                    val obj = el as? JsonObject ?: throw ToolArgumentException("step ${i + 1}: must be an object")
                    try {
                        step(JsonObject(obj.filterValues { it !is JsonNull }))
                    } catch (e: ToolArgumentException) {
                        throw ToolArgumentException("step ${i + 1}: ${e.message}. No step ran")
                    }
                }
            if (steps.dropLast(1).any { it.action == Action.COLLECT }) throw ToolArgumentException("collect must be the last step. No step ran")
            return steps
        }

        private fun step(raw: JsonObject): SeriesStep {
            val any = Args(raw, raw.keys)
            val action = Action.valueOf(any.reqOneOf("action", Action.entries.map { it.name.lowercase() }).uppercase())
            val a = Args(raw, FIELDS.getValue(action) + "action")
            val step =
                SeriesStep(
                    action = action,
                    target = a.str("target")?.trim()?.ifEmpty { null },
                    node = a.str("node"),
                    app = if (action == Action.OPEN) a.reqStr("app") else null,
                    value = if (action == Action.TYPE) a.reqStr("value") else null,
                    submit = a.bool("submit") == true,
                    append = a.bool("append") == true,
                    long = a.bool("long") == true,
                    direction = if (action == Action.SCROLL) a.reqOneOf("direction", DIRECTIONS) else null,
                    key = if (action == Action.KEY) a.reqOneOf("key", KEYS) else null,
                    expect = a.str("expect")?.trim()?.ifEmpty { null },
                    timeoutMs = a.int("timeoutMs")?.coerceIn(0, MAX_WAIT_MS),
                )
            if (step.target != null && step.node != null) throw ToolArgumentException("give target or node, not both")
            if (action == Action.TAP && step.target == null && step.node == null) throw ToolArgumentException("target or node is required")
            return step
        }
    }
}
