package dev.clavent.ui

import dev.clavent.mcp.UndoLedger
import dev.clavent.ui.settings.*
import java.time.ZonedDateTime

internal enum class Reach { PHONE, SCREEN, OUT, MONEY }

internal fun WhatDidIAction.reach() =
    when (kind) {
        ApprovalKind.SCREEN -> Reach.SCREEN
        ApprovalKind.MESSAGE -> Reach.OUT
        ApprovalKind.MONEY -> Reach.MONEY
        else -> Reach.PHONE
    }

internal data class ReachDay(val actions: List<WhatDidIAction>, val now: ZonedDateTime) {
    val end = now.hour + 1
    val refused = actions.count { it.status == WhatDidIStatus.REFUSED }

    fun lane(reach: Reach?) = if (reach == null) actions else actions.filter { it.reach() == reach }
}

internal fun reachDay(
    actions: List<WhatDidIAction>,
    now: ZonedDateTime,
) = ReachDay(
    actions.filter { it.at <= now.toInstant() && it.at.atZone(now.zone).toLocalDate() == now.toLocalDate() }
        .sortedByDescending { it.at },
    now,
)

internal fun undoMinutes(
    at: Long,
    now: Long,
): Int = ((UndoLedger.TTL_MS - (now - at).coerceAtLeast(0) + 59999) / 60000).coerceAtLeast(0).toInt()
