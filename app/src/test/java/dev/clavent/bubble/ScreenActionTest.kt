package dev.clavent.bubble

import dev.clavent.policy.ScreenPrivacyDecision
import dev.clavent.policy.ScreenRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A4/A5 "Bunu yap": the plan preview and prompt the bubble sends before any write step runs. */
class ScreenActionTest {
    private fun allow(
        financialApp: Boolean = false,
        password: Boolean = false,
        redactions: Int = 0,
    ) = ScreenPrivacyDecision.Allow(
        text = "ekran metni",
        redactionCount = redactions,
        hasPasswordField = password,
        financialApp = financialApp,
    )

    @Test fun `an allowed look becomes a preview capped at three steps`() {
        val outcome = planScreenDo("WhatsApp", "  Yarın 10'da görüşelim yaz  ", allow(), busy = false)
        val preview = (outcome as ScreenDoOutcome.Preview).preview
        assertEquals("WhatsApp", preview.appLabel)
        assertEquals("Yarın 10'da görüşelim yaz", preview.instruction)
        assertEquals(3, preview.maxSteps)
        assertEquals(MAX_SCREEN_ACTION_STEPS, preview.maxSteps)
        assertFalse(preview.hasPasswordField)
    }

    @Test fun `a finance app never gets a do preview`() {
        val outcome = planScreenDo("Banka", "havale yap", allow(financialApp = true), busy = false)
        assertEquals(ScreenDoOutcome.Refused(ScreenDoRefusal.FINANCE_APP), outcome)
    }

    @Test fun `gate refusals keep their own reason`() {
        assertEquals(
            ScreenDoOutcome.Refused(ScreenDoRefusal.APP_ACCESS_OFF),
            planScreenDo("X", "yap", ScreenPrivacyDecision.Refuse(ScreenRefusal.APP_ACCESS_OFF), busy = false),
        )
        assertEquals(
            ScreenDoOutcome.Refused(ScreenDoRefusal.SECURE_WINDOW),
            planScreenDo("X", "yap", ScreenPrivacyDecision.Refuse(ScreenRefusal.SECURE_WINDOW), busy = false),
        )
    }

    @Test fun `busy and blank instructions never reach a preview`() {
        assertEquals(ScreenDoOutcome.Busy, planScreenDo("X", "yap", allow(), busy = true))
        assertEquals(ScreenDoOutcome.BlankInstruction, planScreenDo("X", "   ", allow(), busy = false))
        assertEquals(ScreenDoOutcome.BlankInstruction, planScreenDo("X", null, allow(), busy = false))
    }

    @Test fun `the preview carries the password and redaction flags`() {
        val outcome = planScreenDo("X", "yap", allow(password = true, redactions = 2), busy = false)
        val preview = (outcome as ScreenDoOutcome.Preview).preview
        assertTrue(preview.hasPasswordField)
        assertEquals(2, preview.redactionCount)
    }

    @Test fun `the do prompt carries the instruction the step cap and the scoped-approval rule`() {
        val template =
            "Do this: %1\$s. At most %2\$d screen-changing steps, same app only. " +
                "Scoped approval: a task scope for this app and this kind of step " +
                "covers the following steps; anything else asks again. " +
                "Finance or password: stop and ask me."
        val prompt = buildScreenDoPrompt(template, "  Gönder'e dokun ", maxSteps = 3)
        assertTrue(prompt.contains("Do this: Gönder'e dokun."))
        assertTrue(prompt.contains("At most 3"))
        assertTrue(prompt.contains("scope"))
        assertTrue(prompt.contains("Finance"))
        assertFalse(prompt.contains("%1\$s"))
        assertFalse(prompt.contains("%2\$d"))
    }
}
