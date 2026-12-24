package dev.clavent.tools.otp

import dev.clavent.policy.Hardline
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class OtpTest {
    @Before fun setOwnPackage() {
        Hardline.ownPackage = "dev.clavent"
    }

    @Test fun findsTheCodeNextToACodeWord() {
        assertEquals("482913", OtpExtractor.code("Trendyol doğrulama kodunuz: 482913. Kimseyle paylaşmayın."))
        assertEquals("7731", OtpExtractor.code("Your verification code is 7731"))
        assertEquals("120456", OtpExtractor.code("120456 tek kullanımlık şifrenizdir. Getir"))
        assertEquals("G-583920", OtpExtractor.code("G-583920 is your Google verification code."))
    }

    @Test fun ignoresMessagesWithoutACodeWordAndAmountsDatesPhones() {
        assertNull(OtpExtractor.code("Siparişin 345 TL, 12.12.2026 teslim"))
        assertNull(OtpExtractor.code("Kargonuz yola çıktı, takip no 123456789012"))
        assertEquals("5521", OtpExtractor.code("Kodunuz 5521. Tutar: 1.250,00 TL. Bilgi: 0850 222 0 222"))
        assertNull(OtpExtractor.code("Doğrulama için 0555 111 22 33 numarasını arayın"))
    }

    @Test fun anOtpFieldIsRecognisedByHintIdOrShape() {
        assertTrue(OtpField.looksLike(hint = "Doğrulama kodu", viewId = null, maxLength = -1, numeric = false))
        assertTrue(OtpField.looksLike(hint = null, viewId = "com.x:id/otp_input", maxLength = -1, numeric = false))
        assertTrue(OtpField.looksLike(hint = null, viewId = null, maxLength = 6, numeric = true))
        assertTrue("one box of a split code", OtpField.looksLike(hint = null, viewId = null, maxLength = 1, numeric = true))
        assertFalse(OtpField.looksLike(hint = "Ara", viewId = "search_src_text", maxLength = -1, numeric = false))
        assertFalse(OtpField.looksLike(hint = "Telefon numarası", viewId = null, maxLength = 10, numeric = true))
    }

    @Test fun splitBoxesGetOneCharacterEach() {
        assertEquals(listOf("4", "8", "2", "9", "1", "3"), OtpField.split("482913", boxes = 6))
        assertEquals(listOf("482913"), OtpField.split("482913", boxes = 1))
        assertNull("box count does not match", OtpField.split("482913", boxes = 4))
    }

    @Test fun neverIntoFinancialApps() {
        assertFalse(OtpPolicy.mayFill("com.garanti.cepsubesi", "Garanti BBVA"))
        assertFalse(OtpPolicy.mayFill("com.binance.dev", "Binance"))
        assertTrue(OtpPolicy.mayFill("trendyol.com", "Trendyol"))
        assertFalse("not into Clavent itself", OtpPolicy.mayFill("dev.clavent", "Clavent"))
    }

    @Test fun `own package follows the injected applicationId`() {
        Hardline.ownPackage = "dev.clavent"
        assertFalse(OtpPolicy.mayFill("dev.clavent", "Clavent"))
        assertFalse(OtpPolicy.mayFill("dev.clavent.forge", "Clavent"))
        assertFalse("pre-rename install stays blocked", OtpPolicy.mayFill("dev.claudephone", "Orion"))
        assertTrue(OtpPolicy.mayFill("trendyol.com", "Trendyol"))
    }

    @Test fun `unset own package refuses fail-closed`() {
        Hardline.ownPackage = null
        assertFalse(OtpPolicy.mayFill("trendyol.com", "Trendyol"))
    }
}
