package dev.clavent.budget.ui

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.YearMonth
import java.util.Locale

class MainMoneyLabelsTest {
    private val tr = Locale.forLanguageTag("tr")
    private val now = YearMonth.of(2026, 12)

    @Test
    fun `hidden amounts become dots and shown ones keep the thousands dot`() {
        assertEquals("••••", MainMoneyLabels.amount(2_348_000, hidden = true))
        assertEquals("23.480", MainMoneyLabels.amount(2_348_000, hidden = false))
        assertEquals("−1.520", MainMoneyLabels.signed(-152_000))
        assertEquals("+2.000", MainMoneyLabels.signed(200_000))
    }

    @Test
    fun `an eta within a year is a month name and a later one is its year`() {
        assertEquals("Şubat", MainMoneyLabels.eta(YearMonth.of(2027, 2), now, tr))
        assertEquals("Aralık", MainMoneyLabels.eta(now, now, tr))
        assertEquals("2031", MainMoneyLabels.eta(YearMonth.of(2031, 3), now, tr))
    }

    @Test
    fun `a due month reads as short month and year`() {
        assertEquals("Haz 2028", MainMoneyLabels.due(YearMonth.of(2028, 6), tr))
    }

    @Test
    fun `the strip shows the balance, the mask when hidden, nothing when unknown`() {
        assertEquals("23.480", MainMoneyLabels.strip(2_348_000, hidden = false))
        assertEquals("••••", MainMoneyLabels.strip(2_348_000, hidden = true))
        assertEquals(null, MainMoneyLabels.strip(null, hidden = true))
    }

    @Test
    fun `card amounts always show their kurus apart`() {
        assertEquals("76.250" to ",00", MainMoneyLabels.parts(7_625_000, hidden = false))
        assertEquals("42.197" to ",50", MainMoneyLabels.parts(4_219_750, hidden = false))
        assertEquals("−0" to ",50", MainMoneyLabels.parts(-50, hidden = false))
        assertEquals("••••" to "", MainMoneyLabels.parts(4_219_750, hidden = true))
    }
}
