package dev.clavent.ui.settings

import dev.clavent.policy.Refusal
import dev.clavent.ui.ApprovalKind
import dev.clavent.ui.ApprovalLook
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * "Ne yaptım?" (Stitch 45): the audit log as the agent's recent actions. Lines are `<instant> body`;
 * the structured writers are DshApprovals (`dsh session=… tool=… ALLOW|DENY via=… detail=…`),
 * TaskCalls (`phone task=… tool=… ALLOW|DENY via=task allow-list`) and the grant book
 * (`grant id=… scope=tool/pkg/target … action=…`); everything else (futures, unlock, …) is free text.
 *
 * Undo tokens never reach this log (ADR-0047, in-memory only), so no audit row can honestly claim a
 * "geri al" path: the page shows the real decision (allowed/refused) and how it was answered instead.
 */
internal enum class WhatDidIStatus { ALLOWED, REFUSED, OTHER }

/** How an action was answered, from the audit `via=` (or the free-text line). The UI maps each to a string. */
internal enum class WhatDidIVia {
    USER,
    USER_DENIED,
    TASK_ALLOW_LIST,
    SILENT,
    HARDLINE,
    OWNER,
    TIMEOUT,
    CANCELLED,
    ERROR,
    GRANT,
    AUTO,
    OTHER,
    NONE,
}

/** The mockup's filter chips; the category kinds come from [ApprovalLook] on the real tool name. */
internal enum class WhatDidIFilter { TODAY, OUTWARD, MONEY, SCREEN }

/** One parsed audit line: when, what tool, what it read as (detail first line or the tool label), and the verdict. */
internal data class WhatDidIAction(
    val at: Instant,
    val tool: String,
    val title: String,
    val status: WhatDidIStatus,
    val via: WhatDidIVia,
    val kind: ApprovalKind,
)

/** The day line at the page top: the localized date word and the zone every hour is formatted in. */
internal data class WhatDidIDayHeader(
    val dateText: String,
    val zone: ZoneId,
)

/** One hour bucket on the timeline ("09:00"): its actions, oldest first. */
internal data class WhatDidIHourGroup(
    val hour: LocalDateTime,
    val actions: List<WhatDidIAction>,
)

private val REFUSAL_CODES = Refusal.entries.map { it.code }

/** Parses every audit line written by the structured writers; skips lines without an instant or a body. */
internal fun parseWhatDidIActions(lines: List<String>): List<WhatDidIAction> = lines.mapNotNull(::parseWhatDidIAction)

/** One audit line → an action, or null when the line carries no parseable instant/body. */
internal fun parseWhatDidIAction(line: String): WhatDidIAction? {
    val at = line.substringBefore(' ').let { runCatching { Instant.parse(it) }.getOrNull() }
    val body = line.substringAfter(' ', "").trim()
    return if (at == null || body.isEmpty()) {
        null
    } else {
        when {
            body.startsWith("dsh ") -> parseDecisionLine(at, body)
            body.startsWith("phone ") -> parseDecisionLine(at, body)
            body.startsWith("grant ") -> parseGrantLine(at, body)
            else -> parseFreeLine(at, body)
        }
    }
}

/** `… tool=<t> ALLOW|DENY via=<v> detail=<d>` (dsh and phone-task lines share this shape). */
private fun parseDecisionLine(
    at: Instant,
    body: String,
): WhatDidIAction {
    val tool = body.substringAfter("tool=", "").substringBefore(' ').trim().ifEmpty { body.substringBefore(' ') }
    val status =
        when {
            " DENY " in body || body.endsWith(" DENY") -> WhatDidIStatus.REFUSED
            else -> WhatDidIStatus.ALLOWED
        }
    val viaRaw = body.substringAfter(" via=", "").substringBefore(" detail=").trim()
    val detail = body.substringAfter(" detail=", "").trim()
    return WhatDidIAction(
        at = at,
        tool = tool,
        title = detail.substringBefore('\n').trim().ifEmpty { tool.substringAfterLast("__").replace('_', ' ').trim() },
        status = status,
        via = viaOf(viaRaw),
        kind = ApprovalLook.kind(tool),
    )
}

/** `grant id=… scope=<tool>/… action=…`: an action only in the bookkeeping sense — status stays OTHER. */
private fun parseGrantLine(
    at: Instant,
    body: String,
): WhatDidIAction {
    val tool = body.substringAfter("scope=", "").substringBefore(' ').substringBefore('/').ifEmpty { "grant" }
    return WhatDidIAction(
        at = at,
        tool = tool,
        title = body,
        status = WhatDidIStatus.OTHER,
        via = WhatDidIVia.GRANT,
        kind = ApprovalLook.kind(tool),
    )
}

/** Free-text writers (futures, unlock, …): first word is the tool; verdict and via read off markers. */
private fun parseFreeLine(
    at: Instant,
    body: String,
): WhatDidIAction {
    val tool = body.substringBefore(' ')
    val status =
        when {
            " DENY " in body || "denied" in body || "refused" in body || REFUSAL_CODES.any { it in body } ->
                WhatDidIStatus.REFUSED
            " ALLOW " in body || " allowed" in body || "Auto-approved" in body || "Grant-answered" in body ->
                WhatDidIStatus.ALLOWED
            else -> WhatDidIStatus.OTHER
        }
    val via =
        when {
            "Auto-approved" in body -> WhatDidIVia.AUTO
            "Grant-answered" in body -> WhatDidIVia.GRANT
            "quiet window" in body -> WhatDidIVia.SILENT
            else -> WhatDidIVia.NONE
        }
    return WhatDidIAction(at, tool, body, status, via, ApprovalLook.kind(tool))
}

/** Exact `via=` spellings of DshApprovals.record and TaskCalls, refusal codes included. */
private val VIA_BY_RAW =
    mapOf(
        "user" to WhatDidIVia.USER,
        Refusal.USER_DENIED.code to WhatDidIVia.USER_DENIED,
        "task allow-list" to WhatDidIVia.TASK_ALLOW_LIST,
        "read" to WhatDidIVia.SILENT,
        "auto" to WhatDidIVia.AUTO,
        Refusal.HARDLINE.code to WhatDidIVia.HARDLINE,
        "owner not confirmed" to WhatDidIVia.OWNER,
        Refusal.OWNER_UNVERIFIED.code to WhatDidIVia.OWNER,
        "approval timed out" to WhatDidIVia.TIMEOUT,
        Refusal.NOT_ANSWERED.code to WhatDidIVia.TIMEOUT,
        Refusal.ERROR.code to WhatDidIVia.ERROR,
    )

/** The `via=` vocabulary above, plus the prefixed spellings ("hardline: …", "cancelled: …", "approval error: …"). */
private fun viaOf(viaRaw: String): WhatDidIVia =
    VIA_BY_RAW[viaRaw] ?: when {
        viaRaw.startsWith("hardline") -> WhatDidIVia.HARDLINE
        viaRaw.startsWith("cancelled") -> WhatDidIVia.CANCELLED
        viaRaw.startsWith("approval error") -> WhatDidIVia.ERROR
        viaRaw.isEmpty() -> WhatDidIVia.NONE
        else -> WhatDidIVia.OTHER
    }

/** Today's actions, or today's of one kind; [zone] decides both the day and the hour buckets. */
internal fun filterWhatDidIActions(
    actions: List<WhatDidIAction>,
    filter: WhatDidIFilter,
    today: LocalDate,
    zone: ZoneId,
): List<WhatDidIAction> =
    actions.filter { action ->
        action.at.atZone(zone).toLocalDate() == today &&
            when (filter) {
                WhatDidIFilter.TODAY -> true
                WhatDidIFilter.OUTWARD -> action.kind == ApprovalKind.MESSAGE
                WhatDidIFilter.MONEY -> action.kind == ApprovalKind.MONEY
                WhatDidIFilter.SCREEN -> action.kind == ApprovalKind.SCREEN
            }
    }

/** Groups by local hour ("09:00"), hours ascending and actions oldest first — the mockup's timeline order. */
internal fun groupWhatDidIActions(
    actions: List<WhatDidIAction>,
    zone: ZoneId,
): List<WhatDidIHourGroup> =
    actions
        .groupBy { it.at.atZone(zone).toLocalDateTime().truncatedTo(ChronoUnit.HOURS) }
        .toSortedMap()
        .map { (hour, hourActions) -> WhatDidIHourGroup(hour, hourActions.sortedBy { it.at }) }

/** "09:00" — the group header on the timeline. */
internal fun formatWhatDidIHour(hour: LocalDateTime): String = hour.format(HOUR_TIME)

/** "09:12" — the time at the top of an action card. */
internal fun formatWhatDidITime(
    at: Instant,
    zone: ZoneId,
): String = at.atZone(zone).format(HOUR_TIME)

private val HOUR_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
