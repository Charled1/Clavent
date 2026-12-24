package dev.clavent.tools.screen

import dev.clavent.policy.ScreenCounterRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A9: a screen tool call is audited as a look or an action; budget/protected refusals keep their reason. */
class ScreenToolAuditTest {
    @Test fun `a budget-blocked write is a budget refusal`() {
        val blocked = ScreenDoBudget.blocked().text
        assertEquals(
            ScreenCounterRefusal.BUDGET,
            screenToolRefusal(blocked),
        )
    }

    @Test fun `a protected screen result is a secure refusal`() {
        val text = "This screen is protected (banking, passwords). Ask the user to handle this step."
        assertEquals(ScreenCounterRefusal.SECURE_WINDOW, screenToolRefusal(text))
    }

    @Test fun `ordinary results are not refusals`() {
        assertNull(screenToolRefusal("App: WhatsApp (com.whatsapp)"))
        assertNull(screenToolRefusal("Tapped [Send]"))
        assertNull(screenToolRefusal("This screen is protected by a case the user chose"))
    }

    @Test fun `the budget block text starts with the shared prefix`() {
        assertTrue(ScreenDoBudget.blocked().text.startsWith(ScreenDoBudget.BLOCKED_PREFIX))
    }
}
