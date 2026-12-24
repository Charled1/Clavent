package dev.clavent.bubble

import dev.clavent.R
import dev.clavent.policy.ScreenPrivacyDecision
import dev.clavent.policy.ScreenRefusal
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A3 preview model: what the user sees before a screen look is sent. */
class ScreenLookTest {
    private fun allow(
        text: String,
        redactions: Int = 0,
        password: Boolean = false,
    ) = ScreenPrivacyDecision.Allow(
        text = text,
        redactionCount = redactions,
        hasPasswordField = password,
        financialApp = false,
    )

    @Test fun `preview carries the app redactions and a one-line excerpt`() {
        val granted = allow("Merhaba\nAyşe yarın\n[redacted:password]", redactions = 2, password = true)
        val preview = buildScreenSendPreview("WhatsApp", granted)
        assertEquals("WhatsApp", preview.appLabel)
        assertEquals(2, preview.redactionCount)
        assertTrue(preview.hasPasswordField)
        assertFalse(preview.hasImage)
        assertEquals("Merhaba Ayşe yarın [redacted:password]", preview.excerpt)
    }

    @Test fun `long excerpts are ellipsized`() {
        val preview = buildScreenSendPreview("X", allow("a".repeat(400)))
        assertEquals(SCREEN_PREVIEW_EXCERPT_CHARS + 1, preview.excerpt.length)
        assertTrue(preview.excerpt.endsWith("…"))
    }

    @Test fun `the preview step follows the setting and an allowed gate`() {
        assertTrue(shouldShowScreenPreview(showBeforeSend = true, decision = allow("x")))
        assertFalse(shouldShowScreenPreview(showBeforeSend = false, decision = allow("x")))
        assertFalse(
            shouldShowScreenPreview(
                showBeforeSend = true,
                decision = ScreenPrivacyDecision.Refuse(ScreenRefusal.APP_ACCESS_OFF),
            ),
        )
    }

    @Test fun `an optional short text joins the look prompt`() {
        assertEquals("base", screenLookPromptText("base", null))
        assertEquals("base", screenLookPromptText("base", "   "))
        assertEquals("base\nbu ne renk?", screenLookPromptText("base", "  bu ne renk? "))
    }

    @Test fun `refusals map to their own user message`() {
        assertEquals(R.string.screen_look_secure_blocked, screenRefusalLabelRes(ScreenRefusal.SECURE_WINDOW))
        assertEquals(R.string.screen_look_off_blocked, screenRefusalLabelRes(ScreenRefusal.APP_ACCESS_OFF))
    }
}
