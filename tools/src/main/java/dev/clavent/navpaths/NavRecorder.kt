package dev.clavent.navpaths

import dev.clavent.mcp.Effect
import dev.clavent.mcp.ToolResult
import dev.clavent.tools.screen.UiNode
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/**
 * Turns the phone calls of one chat turn into a route (spec 2026-11-27-nav-paths-design §5.1). Only exact taps that
 * can be found again are kept; recording stops at the first typing step (number keys included) and what was typed is
 * never stored. Background
 * task calls, refused or failed calls, deep links and sensitive apps leave nothing behind.
 */
class NavRecorder(
    private val sensitive: (String?) -> Boolean,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var request: String? = null
    private val steps = mutableListOf<NavStep>()
    private var lastEffect: Effect? = null
    private var broken = false
    private var typed = false

    val recording: Boolean @Synchronized get() = request != null

    @Synchronized
    fun begin(request: String) {
        this.request = request.take(MAX_REQUEST_CHARS)
        steps.clear()
        lastEffect = null
        broken = false
        typed = false
    }

    /** [target]: what the screen tool resolved (ScreenSession.takeTarget). [pkgAfter]: foreground package after the call. */
    @Synchronized
    fun onCall(
        name: String,
        args: JsonObject,
        result: ToolResult,
        inTask: Boolean,
        refused: Boolean,
        target: Pair<String?, UiNode>?,
        pkgAfter: String?,
        screenNodes: List<UiNode> = emptyList(),
        beforeScreen: String? = null,
    ) {
        // A saved password is never replayed, so nothing after it (the log-in tap) may become a route (ADR-0042).
        if (request != null && !inTask && name == "password_fill") return breakRoute()
        if (request == null || inTask || broken || typed || name !in RECORDED) return
        if (refused || result.effect == Effect.FAILED || result.effect == Effect.NEEDS_USER) return breakRoute()
        val step = step(name, args, target, pkgAfter) ?: return breakRoute()
        if (step.pkg == null || sensitive(step.pkg)) return breakRoute()
        steps += step.copy(screen = if (pkgAfter == step.pkg) screenKey(screenNodes) else null, beforeScreen = beforeScreen)
        if (step.kind == StepKind.TYPE) typed = true else lastEffect = result.effect
    }

    /** Ends the window. Returns the route only for a successful turn that left a replayable one. */
    @Synchronized
    fun finish(success: Boolean): NavPath? {
        val req = request ?: return null
        request = null
        if (!success || broken || steps.size < MIN_ROUTE_STEPS || lastEffect == null || lastEffect == Effect.NO_CHANGE) return null
        val at = now()
        return NavPath(pkg = steps.first().pkg!!, request = req, steps = steps.toList(), createdAt = at, lastUsedAt = at)
    }

    private fun breakRoute() {
        broken = true
    }

    private fun step(
        name: String,
        args: JsonObject,
        target: Pair<String?, UiNode>?,
        pkgAfter: String?,
    ): NavStep? {
        val pkg = target?.first ?: pkgAfter
        val t = target?.second?.let(Target::of)
        return when (name) {
            "app_open" ->
                if (args.str("uri") != null || (args.str("package") == null && args.str("name") == null)) {
                    null
                } else {
                    NavStep(StepKind.LAUNCH, pkgAfter ?: args.str("package"))
                }
            "screen_tap" ->
                when {
                    t == null || !t.recordable -> null
                    t.isInput -> NavStep(StepKind.TYPE, pkg)
                    else -> NavStep(if (args.bool("long") == true) StepKind.LONG_TAP else StepKind.TAP, pkg, t)
                }
            "screen_scroll" -> NavStep(StepKind.SCROLL, pkg, t?.takeIf { it.recordable }, direction = args.str("direction"))
            "screen_key" -> NavStep(StepKind.KEY, pkg, key = args.str("key"))
            "screen_type" -> NavStep(StepKind.TYPE, pkg, t?.takeIf { it.recordable })
            else -> null
        }
    }

    private fun JsonObject.str(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)

    private fun JsonObject.bool(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull

    companion object {
        const val MIN_ROUTE_STEPS = 2
        const val MAX_REQUEST_CHARS = 300
        private val RECORDED = setOf("app_open", "screen_tap", "screen_scroll", "screen_key", "screen_type")
    }
}
