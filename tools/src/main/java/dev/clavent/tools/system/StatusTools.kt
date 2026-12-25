package dev.clavent.tools.system

import dev.clavent.mcp.Args
import dev.clavent.mcp.Effect
import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.SimpleTool
import dev.clavent.mcp.ToolResult
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.net.URI
import java.time.LocalDate

/** What the approval side looks like now. [pending] = (tool, card title); only the tool name is ever shown. */
data class ApprovalSnapshot(
    val autonomous: Boolean,
    val fullApproval: Boolean,
    val pending: List<Pair<String, String>>,
    val paused: Boolean,
    val protectedScreen: Boolean,
    val disabledGroups: Set<String>,
)

data class RemoteState(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean,
    val hasToken: Boolean,
)

data class McpSnapshot(
    val phonePort: Int?,
    val remote: List<RemoteState>,
)

private const val GROUP = "system"

/**
 * PLAN 2026-12-04 §2 diagnostics: why a call waits or fails. Read-only; no card text, URL query or token is ever
 * returned (a card title may quote a message, a URL query may carry a key).
 */
fun statusTools(
    approval: () -> ApprovalSnapshot,
    mcp: () -> McpSnapshot,
    usage: (Int) -> List<Pair<LocalDate, Pair<Int, Long>>>,
): List<PhoneTool> = listOf(ApprovalStatusTool(approval), McpStatusTool(mcp), QuotaStatusTool(usage))

private class ApprovalStatusTool(
    private val approval: () -> ApprovalSnapshot,
) : SimpleTool(
        "approval_status",
        GROUP,
        Risk.READ,
        "Why a call waits or is refused: work mode (ask or autonomous), full approval, the user's Pause, approval cards " +
            "waiting (tool names only), a protected screen open, tool groups the user turned off.\nPolicy: read runs directly.",
    ) {
    override suspend fun run(args: Args): ToolResult {
        val s = approval()
        val payload =
            buildJsonObject {
                put("mode", if (s.autonomous) "autonomous" else "ask")
                put("full_approval", s.fullApproval)
                put("paused", s.paused)
                putJsonArray("waiting") { s.pending.forEach { add(JsonPrimitive(it.first)) } }
                put("protected_screen", s.protectedScreen)
                putJsonArray("groups_off") { s.disabledGroups.sorted().forEach { add(JsonPrimitive(it)) } }
            }
        return ToolResult(payload.toString(), Effect.NO_CHANGE)
    }
}

private class McpStatusTool(
    private val mcp: () -> McpSnapshot,
) : SimpleTool(
        "mcp_server_status",
        GROUP,
        Risk.READ,
        "The phone tool server (running, port) and the remote MCP servers the user added (name, host, on/off, whether a " +
            "token is saved). Whether the engine reached a server shows in load_tools (tools_unavailable).\nPolicy: read runs directly.",
    ) {
    override suspend fun run(args: Args): ToolResult {
        val s = mcp()
        val payload =
            buildJsonObject {
                putJsonObject("phone") {
                    put("running", s.phonePort != null)
                    s.phonePort?.let { put("port", it) }
                }
                putJsonArray("remote") {
                    s.remote.forEach { r ->
                        addJsonObject {
                            put("id", r.id)
                            put("name", r.name)
                            put("host", runCatching { URI(r.url).host }.getOrNull() ?: "?")
                            put("enabled", r.enabled)
                            put("token_saved", r.hasToken)
                        }
                    }
                }
            }
        return ToolResult(payload.toString(), Effect.NO_CHANGE)
    }
}

private class QuotaStatusTool(
    private val usage: (Int) -> List<Pair<LocalDate, Pair<Int, Long>>>,
) : SimpleTool(
        "quota_status",
        GROUP,
        Risk.READ,
        "Model use measured on the phone: turns and tokens today and on each of the last 7 days. No limit is set in the app; " +
            "a provider's own quota may still stop requests.\nPolicy: read runs directly.",
    ) {
    override suspend fun run(args: Args): ToolResult {
        val days = usage(7)
        val today = days.lastOrNull()
        val payload =
            buildJsonObject {
                putJsonObject("today") {
                    put("turns", today?.second?.first ?: 0)
                    put("tokens", today?.second?.second ?: 0L)
                }
                put("week_tokens", days.sumOf { it.second.second })
                putJsonArray("days") {
                    days.forEach { (d, v) ->
                        addJsonObject {
                            put("date", d.toString())
                            put("turns", v.first)
                            put("tokens", v.second)
                        }
                    }
                }
            }
        return ToolResult(payload.toString(), Effect.NO_CHANGE)
    }
}
