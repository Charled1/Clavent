package dev.clavent.policy

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/** A9: screen-assistant counters (counts only, never screen content) and their audit lines. */
class ScreenCountersTest {
    private val today: LocalDate = LocalDate.of(2026, 12, 14)

    @After fun reset() = ScreenCounters.resetForTest()

    @Test fun `looks actions redactions and refusals by reason are counted per day`() {
        ScreenCounters.recordLook(today, redactions = 2, bytes = 120)
        ScreenCounters.recordLook(today, redactions = 0, bytes = 30)
        ScreenCounters.recordAction(today)
        ScreenCounters.recordRefusal(today, ScreenCounterRefusal.LOCKED)
        ScreenCounters.recordRefusal(today, ScreenCounterRefusal.LOCKED)
        ScreenCounters.recordRefusal(today, ScreenCounterRefusal.BUDGET)

        val day = ScreenCounters.snapshot(today)
        assertEquals(2, day.looks)
        assertEquals(1, day.actions)
        assertEquals(2, day.redactions)
        assertEquals(150L, day.bytes)
        assertEquals(2, day.refusedLocked)
        assertEquals(1, day.refusedBudget)
        assertEquals(0, day.refusedSecure)
        assertEquals(3, day.refusalsTotal)
    }

    @Test fun `other days are not mixed into today`() {
        ScreenCounters.recordLook(today.minusDays(1), redactions = 1, bytes = 10)
        val day = ScreenCounters.snapshot(today)
        assertEquals(0, day.looks)
        assertEquals(1, ScreenCounters.snapshot(today.minusDays(1)).looks)
    }

    @Test fun `days beyond the retention window are pruned`() {
        ScreenCounters.recordLook(today.minusDays(30), redactions = 0, bytes = 1)
        ScreenCounters.recordLook(today, redactions = 0, bytes = 1)
        assertEquals(0, ScreenCounters.snapshot(today.minusDays(30)).looks)
    }

    @Test fun `counters survive a restart through the attached file`() {
        val dir = Files.createTempDirectory("screen-counters").toFile()
        try {
            ScreenCounters.attach(dir)
            ScreenCounters.recordLook(today, redactions = 3, bytes = 42)
            ScreenCounters.resetForTest()
            ScreenCounters.attach(dir)
            val day = ScreenCounters.snapshot(today)
            assertEquals(1, day.looks)
            assertEquals(3, day.redactions)
            assertEquals(42L, day.bytes)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `a corrupt counters file starts empty instead of failing`() {
        val dir = Files.createTempDirectory("screen-counters-corrupt").toFile()
        try {
            File(dir, "screen-counters.json").writeText("{broken")
            ScreenCounters.attach(dir)
            assertEquals(0, ScreenCounters.snapshot(today).looks)
            ScreenCounters.recordLook(today, redactions = 0, bytes = 1)
            assertEquals(1, ScreenCounters.snapshot(today).looks)
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test fun `gate refusals map to counter reasons`() {
        assertEquals(ScreenCounterRefusal.LOCKED, ScreenRefusal.LOCKED.counterReason())
        assertEquals(ScreenCounterRefusal.SECURE_WINDOW, ScreenRefusal.SECURE_WINDOW.counterReason())
        assertEquals(ScreenCounterRefusal.APP_ACCESS_OFF, ScreenRefusal.APP_ACCESS_OFF.counterReason())
    }

    @Test fun `audit lines carry counts and decisions, never screen text`() {
        val look =
            ScreenAudit.lookLine(
                pkg = "com.whatsapp",
                kind = "text",
                bytes = 120,
                redactions = 2,
                refusal = null,
            )
        assertEquals(
            "screen_look pkg=com.whatsapp kind=text bytes=120 redactions=2 decision=allow",
            look,
        )
        val refused =
            ScreenAudit.lookLine(
                pkg = "com.whatsapp",
                kind = "text",
                bytes = 0,
                redactions = 0,
                refusal = ScreenCounterRefusal.LOCKED,
            )
        assertEquals(
            "screen_look pkg=com.whatsapp kind=text bytes=0 redactions=0 decision=refuse reason=locked",
            refused,
        )
        val action =
            ScreenAudit.actionLine(
                pkg = "com.whatsapp",
                tool = "screen_tap",
                effect = "changed",
                refusal = null,
            )
        assertEquals(
            "screen_action pkg=com.whatsapp tool=screen_tap decision=allow effect=changed",
            action,
        )
    }

    @Test fun `audit tokens cannot forge a second audit line`() {
        val line =
            ScreenAudit.actionLine(
                pkg = "com.evil\nscreen_look pkg=x decision=allow",
                tool = "tap\" injected",
                effect = "changed\n forged",
                refusal = ScreenCounterRefusal.BUDGET,
            )
        assertFalse(line.contains("\n"))
        assertFalse(line.contains("decision=allow"))
        assertTrue(line.startsWith("screen_action "))
        assertTrue(line.contains("reason=budget"))
    }

    @Test fun `audit lines fall back to question mark for unknown packages`() {
        val line =
            ScreenAudit.lookLine(pkg = null, kind = "text", bytes = 0, redactions = 0, refusal = null)
        assertTrue(line.contains("pkg=?"))
    }
}
