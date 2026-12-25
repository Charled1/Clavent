package dev.clavent.ui

import dev.clavent.mcp.UndoLedger
import dev.clavent.ui.settings.*
import org.junit.Assert.*
import org.junit.Test
import java.time.*

class ReachDayTest {
    @Test fun localDayAndRefusals() {
        val now = ZonedDateTime.parse("2026-12-23T09:21:00+03:00")
        val a = WhatDidIAction(now.toInstant(), "sms_send", "A", WhatDidIStatus.REFUSED, WhatDidIVia.USER_DENIED, ApprovalKind.MESSAGE)
        val day = reachDay(listOf(a, a.copy(at = a.at.minusSeconds(36000)), a.copy(kind = ApprovalKind.MONEY, status = WhatDidIStatus.ALLOWED)), now)
        assertEquals(2, day.actions.size)
        assertEquals(1, day.refused)
        assertEquals(listOf(a), day.lane(Reach.OUT))
        assertEquals(10, day.end)
    }

    @Test fun expiryRoundsUpWithoutShowingExpiredEntries() {
        assertEquals(1, undoMinutes(0, UndoLedger.TTL_MS - 1))
        assertEquals(0, undoMinutes(0, UndoLedger.TTL_MS))
        assertEquals(21, undoMinutes(0, 540000))
    }
}
