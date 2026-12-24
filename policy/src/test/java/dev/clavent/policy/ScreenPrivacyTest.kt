package dev.clavent.policy

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** A1: the one gate for what a "bu ne" (screen-look) request may send to the model. */
class ScreenPrivacyTest {
    private val base =
        ScreenPrivacy.Input(
            packageName = "com.whatsapp",
            label = "WhatsApp",
            text = "Merhaba Ayşe",
            ownPackage = "dev.clavent",
        )

    private fun allow(decision: ScreenPrivacyDecision): ScreenPrivacyDecision.Allow {
        return decision as ScreenPrivacyDecision.Allow
    }

    @Test fun `app access OFF refuses the look`() {
        val decision = ScreenPrivacy.decide(base.copy(accessLevel = AccessLevel.OFF))
        assertEquals(ScreenPrivacyDecision.Refuse(ScreenRefusal.APP_ACCESS_OFF), decision)
    }

    @Test fun `app access ASK still allows here because the preview asks`() {
        val decision = allow(ScreenPrivacy.decide(base.copy(accessLevel = AccessLevel.ASK)))
        assertEquals("Merhaba Ayşe", decision.text)
    }

    @Test fun `password assignment is redacted`() {
        val decision = allow(ScreenPrivacy.decide(base.copy(text = "Parola: cok-gizli-42\nTamam")))
        assertFalse(decision.text.contains("cok-gizli-42"))
        assertTrue(decision.text.contains("[redacted:"))
        assertTrue(decision.redactionCount >= 1)
    }

    @Test fun `otp-looking codes are redacted`() {
        val decision = allow(ScreenPrivacy.decide(base.copy(text = "Doğrulama kodu 483920 girin\nkod: 729104")))
        assertFalse(decision.text.contains("483920"))
        assertFalse(decision.text.contains("729104"))
        assertTrue(decision.redactionCount >= 2)
    }

    @Test fun `a password field on screen redacts the entered line`() {
        val input = base.copy(text = "Şifre alanına girilen: abc-123-gizli", hasPasswordField = true)
        val decision = allow(ScreenPrivacy.decide(input))
        assertFalse(decision.text.contains("abc-123-gizli"))
        assertTrue(decision.hasPasswordField)
    }

    @Test fun `own sensitive pages redact api keys and the backup password`() {
        val input =
            base.copy(
                packageName = "dev.clavent",
                label = "Orion",
                text = "API anahtarı: yapay-elmas-123456\nYedek parolası: yedek-gizli-99",
                ownSensitivePage = true,
            )
        val decision = allow(ScreenPrivacy.decide(input))
        assertFalse(decision.text.contains("yapay-elmas-123456"))
        assertFalse(decision.text.contains("yedek-gizli-99"))
        assertTrue(decision.redactionCount >= 2)
    }

    @Test fun `finance app reading is allowed and only flagged`() {
        val input =
            base.copy(
                packageName = "com.akbank.android.apps.akbank_direkt",
                label = "Akbank",
                text = "Hesap özeti görüntüleniyor",
            )
        val decision = allow(ScreenPrivacy.decide(input))
        assertTrue(decision.financialApp)
        assertEquals("Hesap özeti görüntüleniyor", decision.text)
        assertEquals(0, decision.redactionCount)
    }

    @Test fun `flag secure blank capture refuses honestly`() {
        val decision = ScreenPrivacy.decide(base.copy(text = "", secureWindow = true))
        assertEquals(ScreenPrivacyDecision.Refuse(ScreenRefusal.SECURE_WINDOW), decision)
    }

    @Test fun `plain screen text passes unchanged`() {
        val decision = allow(ScreenPrivacy.decide(base.copy(text = "Kablosuz kulaklık\n2.499 TL")))
        assertEquals("Kablosuz kulaklık\n2.499 TL", decision.text)
        assertEquals(0, decision.redactionCount)
        assertFalse(decision.financialApp)
        assertFalse(decision.hasPasswordField)
    }

    @Test fun `turn lock admits only one look at a time`() {
        val lock = ScreenTurnLock()
        assertTrue(lock.tryAcquire())
        assertFalse(lock.tryAcquire())
        assertTrue(lock.isHeld)
        lock.release()
        assertFalse(lock.isHeld)
        assertTrue(lock.tryAcquire())
        lock.release()
        lock.release()
        assertFalse(lock.isHeld)
    }
}
