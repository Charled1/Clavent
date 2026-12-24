package dev.clavent.budget

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Amounts are kuruş (spec 2026-12-06 "Net tutar"): nothing is rounded to a whole lira. */
class MoneyTest {
    @Test fun `parse keeps kurus`() {
        assertEquals(125050L, Money.parse("1.250,50"))
        assertEquals(125050L, Money.parse("1250.5"))
        assertEquals(125000L, Money.parse("1250"))
        assertEquals(1250000L, Money.parse("12.500"))
        assertEquals(45000L, Money.parse(" 450 TL "))
        assertEquals(-12000L, Money.parse("-120"))
        assertEquals(-12345L, Money.parse("−123,45"))
        assertNull(Money.parse("abc"))
        assertNull(Money.parse(""))
    }

    /** G1/D8: with several separators the last one is the decimal separator. */
    @Test fun `parse treats the last separator as decimal`() {
        assertEquals(125050L, Money.parse("1,250.50"))
        assertEquals(125050L, Money.parse("1.250.50"))
        assertEquals(125050L, Money.parse("1,250,50"))
        assertEquals(125050L, Money.parse("1.250,50"))
        assertEquals(1250000L, Money.parse("12.500"))
    }

    @Test fun `quick entry keeps separators so the amount parses as typed`() {
        assertEquals("12,50", Money.quickInputFilter("12,50"))
        assertEquals("1.250,50", Money.quickInputFilter("1.250,50"))
        assertEquals("1250", Money.quickInputFilter("12a5b0"))
        assertEquals(1250L, Money.parse(Money.quickInputFilter("12,50")))
    }

    @Test fun `format shows kurus only when there are some`() {
        assertEquals("48.947,50", Money.format(4894750))
        assertEquals("12.000", Money.format(1200000))
        assertEquals("450", Money.format(45000))
        assertEquals("1.000.000", Money.format(100_000_000))
        assertEquals("0,05", Money.format(5))
        assertEquals("−1.250,50", Money.format(-125050))
        assertEquals("−120", Money.format(-12000))
    }

    @Test fun editableAndFormattedAmountsRoundTripWithoutChangingUnits() {
        for (amount in listOf(0L, 5L, 45_000L, 120_045L, 100_000_000L, Long.MIN_VALUE, Long.MAX_VALUE)) {
            assertEquals(amount, Money.parse(Money.input(amount)))
            assertEquals(amount, Money.parse(Money.format(amount)))
        }
        assertEquals("450", Money.input(45_000))
        assertEquals("450,05", Money.input(45_005))
        assertNull(Money.number("92233720368547758.08"))
        assertNull(Money.parse("9999999999999999999999"))
        assertEquals(100_000_000L, Money.parse("1.000.000"))
    }

    @Test fun `lira helper multiplies by a hundred`() {
        assertEquals(1200000L, Money.lira(12_000))
    }
}
