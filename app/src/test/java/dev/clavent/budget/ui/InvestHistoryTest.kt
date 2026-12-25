package dev.clavent.budget.ui

import dev.clavent.invest.AssetClass
import dev.clavent.invest.db.*
import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class InvestHistoryTest {
    private val day = LocalDate.of(2026, 10, 1)
    private val asset = AssetRow(1, AssetClass.GOLD, "GRAM", "Gold", "TRY")

    private fun buy(n: Long) =
        TradeRow(
            n, 1, TradeSide.BUY, BigDecimal.ONE, BigDecimal.TEN, BigDecimal.ZERO,
            "TRY", day.plusDays(n), TradeSource.MANUAL, null,
        )

    private fun price(n: Long) = PriceRow(n, 1, day.plusDays(n).atNoon(), (11 + n).toBigDecimal(), "TRY", "test", PriceOrigin.FEED)

    private fun LocalDate.atNoon() = atTime(12, 0)

    @Test fun priceBeforeFirstPurchaseIsNotAValuationAndLaterBuysDoNotChangeThePast() {
        val points = recordedHistory(listOf(asset), listOf(buy(1), buy(2)), emptyList(), listOf(price(0), price(1), price(2)))
        assertEquals(listOf(10, 20), points.map { it.cost.toInt() })
        assertEquals(listOf(12, 26), points.map { it.value.toInt() })
    }

    @Test fun missingQuotesCannotBeFilledUsingLaterPrices() {
        val points =
            recordedHistory(
                listOf(asset, asset.copy(id = 2)),
                listOf(buy(1), buy(1).copy(assetId = 2)),
                emptyList(),
                listOf(price(1), price(2), price(2).copy(assetId = 2)),
            )
        assertEquals(listOf(day.plusDays(2)), points.map { it.day })
    }

    @Test fun dollarHoldingsNeedTheRateOnTheRecordedDay() {
        val rate = asset.copy(id = 2, cls = AssetClass.COMMODITY, symbol = "USDTRY", archived = true)
        val points =
            recordedHistory(
                listOf(asset.copy(currency = "USD"), rate),
                listOf(buy(1).copy(currency = "USD")),
                emptyList(),
                listOf(price(1).copy(currency = "USD"), price(2).copy(currency = "USD"), price(2).copy(assetId = 2)),
            )
        assertEquals(listOf(169), points.map { it.value.toInt() })
    }

    @Test fun explanationFollowsNetResultAndDoesNotGuessMissingValues() {
        fun reason(vararg amounts: Int) = investmentReason(amounts.mapIndexed { i, v -> i.toString() to v.toBigDecimal() }, false)
        assertEquals(InvestmentReason.Gain("1"), reason(-5, 9, 4))
        assertEquals(InvestmentReason.Loss("0"), reason(-10, 9))
        assertEquals(InvestmentReason.Even, reason(-3, 3))
        assertEquals(InvestmentReason.Unknown, investmentReason(listOf("A" to 3.toBigDecimal()), true))
    }
}
