package dev.clavent.ui.settings

import dev.clavent.ui.ApprovalKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneOffset

/** Stitch 45 (Ne yaptım?): the pure audit-line parsing, filtering and hour grouping behind the page. */
class WhatDidIDoLogicTest {
    private val zone = ZoneOffset.UTC
    private val today: LocalDate = LocalDate.of(2026, 12, 13)

    @Test fun `dsh allow line parses tool, detail title, user via and message kind`() {
        val a =
            parseWhatDidIAction(
                "2026-12-13T09:12:00Z dsh session=s1 tool=mcp__phone__sms_send ALLOW via=user detail=Send SMS to Ayse",
            )
        assertNotNull(a)
        a!!
        assertEquals(Instant.parse("2026-12-13T09:12:00Z"), a.at)
        assertEquals("mcp__phone__sms_send", a.tool)
        assertEquals("Send SMS to Ayse", a.title)
        assertEquals(WhatDidIStatus.ALLOWED, a.status)
        assertEquals(WhatDidIVia.USER, a.via)
        assertEquals(ApprovalKind.MESSAGE, a.kind)
    }

    @Test fun `dsh deny hardline line is refused with the command as title`() {
        val a =
            parseWhatDidIAction(
                "2026-12-13T10:05:00Z dsh session=s1 tool=Bash DENY via=hardline: blocked detail=rm -rf /",
            )
        assertNotNull(a)
        assertEquals(WhatDidIStatus.REFUSED, a!!.status)
        assertEquals(WhatDidIVia.HARDLINE, a.via)
        assertEquals("rm -rf /", a.title)
    }

    @Test fun `dsh read allow and user-denied lines map their via`() {
        val read =
            parseWhatDidIAction("2026-12-13T09:30:00Z dsh session=s1 tool=read ALLOW via=read detail=/home/week.txt")
        assertEquals(WhatDidIVia.SILENT, read!!.via)
        assertEquals(WhatDidIStatus.ALLOWED, read.status)
        val denied =
            parseWhatDidIAction("2026-12-13T09:31:00Z dsh session=s1 tool=Write DENY via=user_denied detail=/tmp/x")
        assertEquals(WhatDidIVia.USER_DENIED, denied!!.via)
        assertEquals(WhatDidIStatus.REFUSED, denied.status)
    }

    @Test fun `phone task line has no detail, so the tool label is the title`() {
        val a =
            parseWhatDidIAction(
                "2026-12-13T11:40:00Z phone task=t1 tool=mcp__phone__screen_tap ALLOW via=task allow-list",
            )
        assertNotNull(a)
        assertEquals("screen tap", a!!.title)
        assertEquals(WhatDidIVia.TASK_ALLOW_LIST, a.via)
        assertEquals(ApprovalKind.SCREEN, a.kind)
        assertEquals(WhatDidIStatus.ALLOWED, a.status)
    }

    @Test fun `grant, futures and generic approval lines parse instead of being dropped`() {
        val grant =
            parseWhatDidIAction(
                "2026-12-13T08:00:00Z grant id=g1 scope=sms_send/com.whatsapp/+90*** span=HOUR action=CREATE",
            )
        assertNotNull(grant)
        assertEquals("sms_send", grant!!.tool)
        assertEquals(WhatDidIStatus.OTHER, grant.status)
        assertEquals(WhatDidIVia.GRANT, grant.via)
        assertEquals(ApprovalKind.MESSAGE, grant.kind)
        assertTrue(grant.title.contains("grant id=g1"))

        val futures = parseWhatDidIAction("2026-12-13T12:02:00Z futures order complete position=p1")
        assertNotNull(futures)
        assertEquals("futures", futures!!.tool)
        assertEquals(ApprovalKind.MONEY, futures.kind)
        assertEquals(WhatDidIStatus.OTHER, futures.status)

        val allowed = parseWhatDidIAction("2026-12-13T07:00:00Z approval Approval #7 allowed")
        assertEquals(WhatDidIStatus.ALLOWED, allowed!!.status)
        val refused = parseWhatDidIAction("2026-12-13T07:01:00Z approval Approval #8 user_denied")
        assertEquals(WhatDidIStatus.REFUSED, refused!!.status)
        val auto = parseWhatDidIAction("2026-12-13T07:02:00Z approval Auto-approved phone_read: Title")
        assertEquals(WhatDidIVia.AUTO, auto!!.via)
        assertEquals(WhatDidIStatus.ALLOWED, auto.status)
    }

    @Test fun `lines without a timestamp or a body are skipped`() {
        assertNull(parseWhatDidIAction("garbage line without a timestamp ALLOW"))
        assertNull(parseWhatDidIAction(""))
        assertNull(parseWhatDidIAction("2026-12-13T09:12:00Z"))
        assertNull(parseWhatDidIAction("2026-12-13T09:12:00Z "))
    }

    @Test fun `actions group by hour ascending, newest group last like the mockup timeline`() {
        val actions =
            parseWhatDidIActions(
                listOf(
                    "2026-12-13T12:02:00Z dsh session=s tool=Write ALLOW via=user detail=c",
                    "2026-12-13T09:30:00Z dsh session=s tool=Write ALLOW via=user detail=b",
                    "2026-12-13T09:12:00Z dsh session=s tool=Write ALLOW via=user detail=a",
                    "2026-12-13T10:05:00Z dsh session=s tool=Write ALLOW via=user detail=d",
                ),
            )
        val groups = groupWhatDidIActions(actions, zone)
        assertEquals(
            listOf(
                LocalDateTime.of(2026, 12, 13, 9, 0),
                LocalDateTime.of(2026, 12, 13, 10, 0),
                LocalDateTime.of(2026, 12, 13, 12, 0),
            ),
            groups.map { it.hour },
        )
        assertEquals(listOf("a", "b"), groups[0].actions.map { it.title })
        assertEquals(listOf("d"), groups[1].actions.map { it.title })
        assertEquals(listOf("c"), groups[2].actions.map { it.title })
    }

    @Test fun `filters scope to today and to the approval kind behind the chip`() {
        val actions =
            parseWhatDidIActions(
                listOf(
                    "2026-12-13T09:12:00Z dsh session=s tool=mcp__phone__sms_send ALLOW via=user detail=msg",
                    "2026-12-13T09:30:00Z phone task=t tool=mcp__phone__screen_tap ALLOW via=task allow-list",
                    "2026-12-13T10:05:00Z futures order complete position=p1",
                    "2026-12-12T23:59:00Z dsh session=s tool=mcp__phone__sms_send ALLOW via=user detail=old",
                ),
            )
        assertEquals(3, filterWhatDidIActions(actions, WhatDidIFilter.TODAY, today, zone).size)
        assertEquals(
            listOf("msg"),
            filterWhatDidIActions(actions, WhatDidIFilter.OUTWARD, today, zone).map { it.title },
        )
        assertEquals(1, filterWhatDidIActions(actions, WhatDidIFilter.MONEY, today, zone).size)
        assertEquals(
            listOf("screen tap"),
            filterWhatDidIActions(actions, WhatDidIFilter.SCREEN, today, zone).map { it.title },
        )
    }

    @Test fun `hour and time format zero-padded hh mm`() {
        assertEquals("09:00", formatWhatDidIHour(LocalDateTime.of(2026, 12, 13, 9, 0)))
        assertEquals("09:12", formatWhatDidITime(Instant.parse("2026-12-13T09:12:00Z"), zone))
        assertEquals("12:02", formatWhatDidITime(Instant.parse("2026-12-13T12:02:00Z"), zone))
    }

    @Test fun `a decision line without detail falls back to the readable tool label`() {
        val sms =
            parseWhatDidIAction(
                "2026-12-13T09:12:00Z phone task=t1 tool=mcp__phone__sms_send ALLOW via=task allow-list",
            )
        assertEquals("sms send", sms!!.title)
        val bash = parseWhatDidIAction("2026-12-13T09:13:00Z dsh session=s tool=Bash ALLOW via=user")
        assertEquals("Bash", bash!!.title)
    }

    @Test fun `a sent message and moved money are blocked, a refusal changed nothing`() {
        fun block(line: String) = undoBlockOf(parseWhatDidIAction(line)!!)
        val sent = "2026-12-13T09:12:00Z dsh session=s1 tool=mcp__phone__sms_send ALLOW via=user detail=msg"
        assertEquals(UndoBlock.MESSAGE_SENT, block(sent))
        val denied =
            "2026-12-13T09:12:00Z dsh session=s1 tool=mcp__phone__sms_send DENY " +
                "via=user_denied detail=msg"
        assertEquals(UndoBlock.NOTHING_CHANGED, block(denied))
        val money =
            "2026-12-13T09:12:00Z dsh session=s1 tool=mcp__phone__futures_order_place ALLOW " +
                "via=user detail=order"
        assertEquals(UndoBlock.MONEY_MOVED, block(money))
        assertEquals(UndoBlock.MONEY_MOVED, block("2026-12-13T12:02:00Z futures order complete position=p1"))
        val toggle =
            "2026-12-13T12:02:00Z dsh session=s2 tool=mcp__phone__wifi_set ALLOW " +
                "via=user detail=Turn Wi-Fi off"
        assertNull(block(toggle))
    }
}
