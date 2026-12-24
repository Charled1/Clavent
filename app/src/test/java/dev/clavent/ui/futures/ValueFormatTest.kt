package dev.clavent.ui.futures

import org.junit.Assert.assertEquals
import org.junit.Test

class ValueFormatTest {
    @Test fun `small tick and quantity values are not rounded to zero`() {
        assertEquals("0.00001234", fmtValue(0.00001234))
        assertEquals("0.00000001", fmtValue(0.00000001))
        assertEquals("123.45", fmtValue(123.45))
    }

    @Test
    fun risk_and_reward_ratio_show_two_decimals_in_the_locale() {
        assertEquals("0,61", fmt2(0.6104000000000005, java.util.Locale.forLanguageTag("tr")))
        assertEquals("2.63", fmt2(2.628447024673436, java.util.Locale.US))
    }
}
