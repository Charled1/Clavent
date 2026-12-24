package dev.clavent.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** A7: a screen look on a locked, unverified session is refused before anything is read out. */
class ScreenPrivacyLockTest {
    private val base =
        ScreenPrivacy.Input(
            packageName = "com.whatsapp",
            label = "WhatsApp",
            text = "Merhaba Ayşe",
            ownPackage = "dev.clavent",
        )

    @Test fun `a locked unverified session refuses the look`() {
        val decision = ScreenPrivacy.decide(base.copy(lockedUnverified = true))
        assertEquals(ScreenPrivacyDecision.Refuse(ScreenRefusal.LOCKED), decision)
    }

    @Test fun `the locked refusal wins over secure-window and app-access refusals`() {
        val decision =
            ScreenPrivacy.decide(
                base.copy(
                    lockedUnverified = true,
                    secureWindow = true,
                    accessLevel = AccessLevel.OFF,
                ),
            )
        assertEquals(ScreenPrivacyDecision.Refuse(ScreenRefusal.LOCKED), decision)
    }

    @Test fun `an unlocked session still allows the look`() {
        val decision = ScreenPrivacy.decide(base.copy(lockedUnverified = false))
        val allowed = decision as ScreenPrivacyDecision.Allow
        assertEquals("Merhaba Ayşe", allowed.text)
        assertTrue(decision.text.isNotBlank())
    }
}
