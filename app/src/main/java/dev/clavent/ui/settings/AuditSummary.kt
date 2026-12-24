package dev.clavent.ui.settings

import dev.clavent.policy.Refusal
import java.time.Duration
import java.time.Instant

/** Last-24-hours counts behind the audit row: entries, approvals, refusals (see [auditSummary]). */
internal data class AuditSummary(
    val total: Int,
    val allowed: Int,
    val refused: Int,
)

private val REFUSAL_CODES = Refusal.entries.map { it.code }

/**
 * Counts audit.log lines in the last 24 hours. Lines are `<instant> TAG message`: the dsh decider writes
 * `ALLOW`/`DENY`, the approval centre writes `allowed`, auto/quiet/grant answers and refusal codes.
 */
internal fun auditSummary(
    lines: List<String>,
    now: Instant,
): AuditSummary {
    val window = auditWindowLines(lines, now)
    return AuditSummary(
        total = window.size,
        allowed = window.count { isAllowedLine(it) && !isRefusedLine(it) },
        refused = window.count { isRefusedLine(it) },
    )
}

private fun isRefusedLine(line: String): Boolean =
    line.contains(" DENY ") || line.contains("denied") || line.contains("refused") || REFUSAL_CODES.any { it in line }

private fun isAllowedLine(line: String): Boolean =
    line.contains(" ALLOW ") || line.contains(" allowed") || line.contains("Auto-approved") ||
        line.contains("Allowed ") || line.contains("Grant-answered")

/** Audit lines inside the same 24-hour window, oldest first, capped for the dialog. */
internal fun auditWindowLines(
    lines: List<String>,
    now: Instant,
): List<String> {
    val from = now.minus(Duration.ofDays(1))
    return lines.filter { line ->
        val at = line.substringBefore(' ').let { runCatching { Instant.parse(it) }.getOrNull() }
        at != null && !at.isBefore(from) && !at.isAfter(now)
    }
}
