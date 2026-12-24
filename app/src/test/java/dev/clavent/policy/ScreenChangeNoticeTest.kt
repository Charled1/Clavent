package dev.clavent.policy

import dev.clavent.tools.screen.ScreenChange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Spec 2026-12-06 screen-changed notice: shown 20 s, gone on a new approval or ✕. */
class ScreenChangeNoticeTest {
    private val change = ScreenChange(ScreenChange.Why.GONE, "com.whatsapp", sending = false)

    @Test fun `the notice lasts twenty seconds`() {
        val n = ApprovalCenter.Notice(1, change, at = 1_000)
        assertTrue(ApprovalCenter.noticeVisible(n, 1_000 + 19_999))
        assertFalse(ApprovalCenter.noticeVisible(n, 1_000 + 20_000))
        assertFalse(ApprovalCenter.noticeVisible(null, 0))
    }

    @Test fun `closing removes only that notice`() {
        val n = ApprovalCenter.Notice(4, change, at = 0)
        assertEquals(n, ApprovalCenter.cleared(n, 3))
        assertNull(ApprovalCenter.cleared(n, 4))
    }

    @Test fun `a new approval clears the notice before it is queued`() {
        val src = File("../policy/src/main/java/dev/clavent/policy/ApprovalCenter.kt").readText()
        val ask = src.substringAfter("override suspend fun ask(")
        assertTrue(ask.indexOf("_notice.value = null") in 0 until ask.indexOf("_pending.update { it + p }"))
    }
}
