package dev.clavent.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Design plan Faz 3: every approval reads the same way — what kind of risk, what will happen, what it changes. */
class ApprovalLookTest {
    @Test fun `tool names map to the kind of risk`() {
        assertEquals(ApprovalKind.MESSAGE, ApprovalLook.kind("mcp__phone__notif_reply"))
        assertEquals(ApprovalKind.LOCK, ApprovalLook.kind("password_fill"))
        assertEquals(ApprovalKind.LOCK, ApprovalLook.kind("screen_unlock"))
        assertEquals(ApprovalKind.MONEY, ApprovalLook.kind("futures_order_place"))
        assertEquals(ApprovalKind.SYSTEM, ApprovalLook.kind("android_shell"))
        assertEquals(ApprovalKind.SCREEN, ApprovalLook.kind("mcp__phone__screen_tap"))
        assertEquals(ApprovalKind.OTHER, ApprovalLook.kind("calendar_events"))
    }

    @Test fun `only structured detail is shown in monospace`() {
        assertTrue(ApprovalLook.looksLikeData("{\"text\":\"naber\"}"))
        assertTrue(ApprovalLook.looksLikeData("  [1, 2]"))
        assertFalse(ApprovalLook.looksLikeData("Büşra ❤'ya \"naber aşkım\" gönderilecek"))
    }

    @Test fun `no stands left of yes`() {
        val src = File("src/main/java/dev/clavent/ui/ApprovalSheet.kt").readText()
        val row = src.substringAfter("fun AnswerPair(").substringAfter("Row(")
        assertTrue(row.indexOf("no(") in 0 until row.indexOf("yes("))
    }
}
