package dev.clavent.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class CaptionCaseTest {
    @Test fun `turkish captions keep the dotted capital i`() {
        assertEquals("TERCİHLER", captionCase("Tercihler", Locale.forLanguageTag("tr-TR")))
        assertEquals("GELİŞMİŞ", captionCase("Gelişmiş", Locale.forLanguageTag("tr-TR")))
    }

    @Test fun `english captions are plain upper case`() {
        assertEquals("PREFERENCES", captionCase("Preferences", Locale.ENGLISH))
    }
}
