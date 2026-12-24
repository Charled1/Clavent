package dev.clavent.invest

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class TradeFormTest {
    private val today = LocalDate.of(2026, 11, 26)

    @Test fun parsesTurkishInput() {
        val t = TradeForm.parse("40", "345,00", "", "02.11.2026", today).getOrThrow()
        assertEquals(0, BigDecimal("40").compareTo(t.quantity))
        assertEquals(0, BigDecimal("345.00").compareTo(t.price))
        assertEquals(0, BigDecimal.ZERO.compareTo(t.fee))
        assertEquals(LocalDate.of(2026, 11, 2), t.date)
    }

    @Test fun zeroQuantityFails() = assertTrue(TradeForm.parse("0", "345", "", "", today).isFailure)

    @Test fun negativePriceFails() = assertTrue(TradeForm.parse("40", "-1", "", "", today).isFailure)

    @Test fun impossibleDateFails() = assertTrue(TradeForm.parse("40", "345", "", "31.02.2026", today).isFailure)

    @Test fun emptyDateIsToday() = assertEquals(today, TradeForm.parse("40", "345", "", " ", today).getOrThrow().date)

    @Test fun negativeFeeFails() = assertTrue(TradeForm.parse("40", "345", "-2", "", today).isFailure)

    @Test fun tryPriceThousandsDot() {
        assertEquals(0, BigDecimal("3100").compareTo(TradeForm.parse("5", "3.100", "", "", today, tryPriced = true).getOrThrow().price))
        assertEquals(0, BigDecimal("3.1").compareTo(TradeForm.parse("5", "3.100", "", "", today, tryPriced = false).getOrThrow().price))
    }
}
