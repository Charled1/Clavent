package dev.clavent.budget.ui

import dev.clavent.invest.db.TradeRow
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class RealizedPerTradeTest {
    private fun t(
        id: Long,
        side: TradeSide,
        qty: Int,
        price: Int,
        day: Int,
    ) = TradeRow(id, 1, side, BigDecimal(qty), BigDecimal(price), BigDecimal.ZERO, "TRY", LocalDate.of(2026, 11, day), TradeSource.MANUAL, null)

    @Test fun eachSellGetsItsOwnGain() {
        // Newest first, as the asset screen lists them: buy 10@100, buy 10@200 (avg 150), sell 5@170 (+100), sell 5@140 (−50).
        val trades = listOf(t(4, TradeSide.SELL, 5, 140, 4), t(3, TradeSide.SELL, 5, 170, 3), t(2, TradeSide.BUY, 10, 200, 2), t(1, TradeSide.BUY, 10, 100, 1))
        val r = realizedPerTrade(trades)
        assertEquals(setOf(3L, 4L), r.keys)
        assertEquals(0, BigDecimal(100).compareTo(r.getValue(3)))
        assertEquals(0, BigDecimal(-50).compareTo(r.getValue(4)))
    }
}
