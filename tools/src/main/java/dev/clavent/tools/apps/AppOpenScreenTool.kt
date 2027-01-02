package dev.clavent.tools.apps

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolArgumentException
import dev.clavent.mcp.ToolResult
import dev.clavent.mcp.Verification
import java.net.URI

/**
 * Screens any caller (deep link or [AppOpenScreenTool]) may navigate to, by lowercase id.
 * The value is the `MainActivity` destination name the `tab` extra already accepts.
 * `SETUP` (the first-run wizard) is deliberately absent: a link must never force the wizard.
 */
object OpenScreens {
    private val destinations =
        linkedMapOf(
            "chat" to "CHAT",
            "today" to "TODAY",
            "apps" to "APPS",
            "automations" to "AUTOMATION",
            "automation" to "AUTOMATION",
            "tasks" to "AUTOMATION",
            "checklists" to "CHECKLISTS",
            "budget" to "BUDGET",
            "memory" to "MEMORY",
            "futures" to "FUTURES",
            "health" to "HEALTH",
            "sports" to "SPORTS",
            "proactive" to "PROACTIVE",
            "goals" to "GOALS",
            "opportunity" to "OPPORTUNITY",
            "social" to "SOCIAL",
            "settings" to "SETTINGS",
            "diagnostics" to "DIAGNOSTICS",
            "diag" to "DIAGNOSTICS",
            "mcp-skills" to "SETTINGS",
            "skills" to "SETTINGS",
            "gaps" to "SETTINGS",
            "own-tools" to "SETTINGS",
            "about" to "SETTINGS",
            "exam" to "SETTINGS",
            "mail" to "SETTINGS",
            "pc" to "PC",
        )

    /** Every accepted screen id, in destination order (the tool schema enum). */
    val ids: List<String> = destinations.keys.toList()

    fun destinationName(id: String): String? = destinations[id.lowercase()]
}

/** What became of an opened screen: seen in front, asked for but not seen, or not even asked for. */
enum class ScreenOpening { SHOWN, ASKED, FAILED }

/** Opens one allowlisted screen of this app; navigation only, never an action or a message. */
class AppOpenScreenTool(
    private val open: suspend (screenId: String) -> ScreenOpening,
) : SimpleTool(
        name = "app_open_screen",
        group = "apps",
        risk = Risk.READ,
        description =
            "Open a screen of this app (chat, today, apps, automations, checklists, budget, memory, futures, " +
                "health, sports, proactive, goals, opportunity (earning ideas), settings, diagnostics). " +
                "MCP and skills, pc (the user's paired computer and the agents working there), gaps (jobs the agent could not do) own-tools (tools it wrote) and exam (how it did on jobs with known answers) included. It only navigates: it never sends a message, " +
                "fills a field or runs an action.\nPolicy: read runs directly.",
        build = { string("screen", "Screen to open", required = true, enum = OpenScreens.ids) },
        needsUnlock = false,
    ) {
    override suspend fun run(args: Args): ToolResult {
        val screen = args.reqOneOf("screen", OpenScreens.ids)
        OpenScreens.destinationName(screen)
            ?: throw ToolArgumentException("screen must be one of ${OpenScreens.ids.joinToString()}")
        return when (open(screen)) {
            ScreenOpening.SHOWN -> ToolResult("Opened the $screen screen; it is in front.", Effect.SWITCHED_APP, verification = Verification.VERIFIED)
            ScreenOpening.ASKED ->
                ToolResult(
                    "Asked for the $screen screen, but it did not come to the front (the phone may be locked or another app in use). Look before you go on.",
                    Effect.SWITCHED_APP,
                    verification = Verification.UNVERIFIED,
                )
            ScreenOpening.FAILED -> ToolResult("Could not open the $screen screen.", Effect.FAILED)
        }
    }
}

/** The first path segment of an `clavent://open/<screen>` link, or null when [data] is not one. */
fun deepLinkSegment(data: String?): String? {
    val uri = data?.takeIf { it.isNotBlank() }?.let { runCatching { URI(it) }.getOrNull() }
    return uri
        ?.takeIf {
            "clavent".equals(it.scheme, ignoreCase = true) &&
                "open".equals(it.host, ignoreCase = true)
        }?.path
        ?.split('/')
        ?.firstOrNull { it.isNotEmpty() }
}
