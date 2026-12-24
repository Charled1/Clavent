package dev.clavent.tools.screen

import dev.clavent.mcp.PhoneTool
import dev.clavent.mcp.Risk
import dev.clavent.mcp.ToolContext
import dev.clavent.mcp.ToolResult
import dev.clavent.policy.ScreenAudit
import dev.clavent.policy.ScreenCounterRefusal
import dev.clavent.policy.ScreenCounters
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate

/**
 * A9: the audit sink for screen tool calls, wired to the on-device audit log by the app
 * (ToolRegistry). The default is a no-op so unit tests and early startup never fail on it.
 * Lines carry package, tool, effect and byte counts only — never screen text.
 */
object ScreenToolAudit {
    @Volatile var sink: (String) -> Unit = {}

    /** Emits one already-formatted audit line; a failing sink must never fail the tool call. */
    fun emit(line: String) {
        runCatching { sink(line) }
    }
}

/** The protected-screen result text every FLAG_SECURE refusal carries (A10 latch reuses it). */
const val PROTECTED_SCREEN_TEXT =
    "This screen is protected (banking, passwords). Ask the user to handle this step."

/**
 * The refusal a screen tool result represents, when it is not an ordinary look/action:
 * a step-budget block (A5) or a protected (FLAG_SECURE) screen. Other results are not refusals.
 */
fun screenToolRefusal(text: String): ScreenCounterRefusal? =
    when {
        text.startsWith(ScreenDoBudget.BLOCKED_PREFIX) -> ScreenCounterRefusal.BUDGET
        text.startsWith(PROTECTED_SCREEN_TEXT) -> ScreenCounterRefusal.SECURE_WINDOW
        else -> null
    }

/**
 * A9 wrapper around every screen tool: counts one look (READ) or action (WRITE+) per call and
 * emits one audit line with the decision. Package comes from the shared session's last read —
 * the screen the tools actually worked on — never from model arguments.
 */
class AuditedScreenTool(
    private val inner: PhoneTool,
    private val session: ScreenSession,
) : PhoneTool by inner {
    override suspend fun execute(
        args: JsonObject,
        ctx: ToolContext,
    ): ToolResult {
        val result = inner.execute(args, ctx)
        record(result)
        return result
    }

    private fun record(result: ToolResult) {
        val pkg = session.last?.packageName
        val refusal = screenToolRefusal(result.text)
        if (inner.risk == Risk.READ) {
            recordLook(pkg, result, refusal)
        } else {
            recordAction(pkg, result, refusal)
        }
    }

    private fun recordLook(
        pkg: String?,
        result: ToolResult,
        refusal: ScreenCounterRefusal?,
    ) {
        val day = LocalDate.now()
        if (refusal != null) {
            ScreenCounters.recordRefusal(day, refusal)
            ScreenToolAudit.emit(
                ScreenAudit.lookLine(
                    pkg = pkg,
                    kind = captureKind(inner.name),
                    bytes = 0,
                    redactions = 0,
                    refusal = refusal,
                ),
            )
        } else {
            val bytes = result.text.length
            ScreenCounters.recordLook(day, redactions = 0, bytes = bytes)
            ScreenToolAudit.emit(
                ScreenAudit.lookLine(
                    pkg = pkg,
                    kind = captureKind(inner.name),
                    bytes = bytes,
                    redactions = 0,
                    refusal = null,
                ),
            )
        }
    }

    private fun recordAction(
        pkg: String?,
        result: ToolResult,
        refusal: ScreenCounterRefusal?,
    ) {
        val day = LocalDate.now()
        if (refusal != null) {
            ScreenCounters.recordRefusal(day, refusal)
        } else {
            ScreenCounters.recordAction(day)
        }
        ScreenToolAudit.emit(
            ScreenAudit.actionLine(
                pkg = pkg,
                tool = inner.name,
                effect = result.effect.name.lowercase(),
                refusal = refusal,
            ),
        )
    }

    private fun captureKind(toolName: String): String =
        when (toolName) {
            "screen_capture" -> "image"
            "screen_ocr" -> "ocr"
            "screen_find_text" -> "find"
            "screen_wait" -> "wait"
            else -> "text"
        }
}
