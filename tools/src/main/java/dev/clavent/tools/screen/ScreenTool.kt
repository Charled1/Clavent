package dev.clavent.tools.screen

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SchemaBuilder
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.schema
import kotlinx.serialization.json.JsonObject

internal const val ENABLE_HINT =
    A11Y_OFF_HINT

/** Wired by the app (G2/A1 seam): marks Clavent's own action so it does not look like the user (ADR-0042). */
var agentActionHook: () -> Unit = {}

abstract class ScreenTool(
    final override val name: String,
    final override val risk: Risk,
    description: String,
    build: SchemaBuilder.() -> Unit = {},
    /** The background screen, so the tool can check where it should act before running. */
    private val agent: AgentScreen? = null,
) : PhoneTool {
    private val built = schema(build)
    final override val inputSchema: JsonObject = built.first
    private val keys = built.second
    final override val needsUnlock = true
    final override val group = "screen"
    final override val description =
        description + "\nPolicy: " +
            when (risk) {
                Risk.READ -> "read runs directly; needs unlock."
                else -> "may ask on the phone for taps that send, pay or delete; needs unlock; blocked in banking/finance apps."
            }

    final override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        // Clavent's own actions echo back as accessibility events; around each one they must not look like the user
        // (re-lock after Clavent's unlock, ADR-0042).
        if (risk == Risk.READ) return executeOn(args, ctx)
        agentActionHook()
        try {
            return executeOn(args, ctx)
        } finally {
            agentActionHook()
        }
    }

    private suspend fun executeOn(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val parsed = Args(args, keys)
        val service = PhoneAccessibilityService.instance ?: return ToolResult(a11yUnavailableText(), Effect.NEEDS_USER)
        val bg = agent ?: return budgeted(risk) { run(parsed, ctx, service) }
        bg.refresh()
        if ("screen" !in keys) return budgeted(risk) { run(parsed, ctx, service) }
        if (parsed.str("screen") == "user") return bg.onUserScreen { budgeted(risk) { run(parsed, ctx, service) } }
        val result = budgeted(risk) { run(parsed, ctx, service) }
        if (!bg.onBackground) return result
        // Say which screen this was, so a question about the user's own screen is answered from the right one.
        val userApp =
            (bg.userApp() ?: service.foregroundPackage)?.let { pkg ->
                runCatching { service.packageManager.getApplicationLabel(service.packageManager.getApplicationInfo(pkg, 0)).toString() }
                    .getOrDefault(pkg)
            } ?: "?"
        val note =
            "[Background screen: the user does not see this. The user's own screen shows: $userApp. " +
                "If they asked about their screen, call again with screen=user.]\n"
        return result.copy(text = note + result.text)
    }

    protected abstract suspend fun run(
        args: Args,
        ctx: ToolContext,
        service: PhoneAccessibilityService,
    ): ToolResult
}
