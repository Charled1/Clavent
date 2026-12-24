package dev.clavent.invest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal

class InvestFormatTest {
    @Test fun wholeLira() {
        assertEquals("412.850 ₺", InvestFormat.tl(BigDecimal("412850.49")))
        assertEquals("412.851 ₺", InvestFormat.tl(BigDecimal("412850.5")))
        assertEquals("−1.500 ₺", InvestFormat.tl(BigDecimal("-1500")))
    }

    @Test fun percent() {
        assertEquals("+%10,3", InvestFormat.pct(10.3))
        assertEquals("−%2,0", InvestFormat.pct(-2.0))
        assertEquals("%0,0", InvestFormat.pct(0.0))
    }

    @Test fun quantity() {
        assertEquals("25", InvestFormat.qty(BigDecimal("25.000")))
        assertEquals("0,0012", InvestFormat.qty(BigDecimal("0.00120000")))
        assertEquals("1.250,5", InvestFormat.qty(BigDecimal("1250.5")))
    }

    @Test fun deviationFlag() {
        assertTrue(InvestFormat.deviationFlag(5.0))
        assertTrue(InvestFormat.deviationFlag(-6.0))
        assertFalse(InvestFormat.deviationFlag(4.9))
        assertFalse(InvestFormat.deviationFlag(null))
    }
}
