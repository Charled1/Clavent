package dev.clavent.invest

import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.budget.db.EntryRow
import dev.clavent.invest.db.AssetRow
import dev.clavent.invest.db.DepositRow
import dev.clavent.invest.db.PriceOrigin
import dev.clavent.invest.db.PriceRow
import dev.clavent.invest.db.TradeRow
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.LocalDate
import java.time.LocalDateTime

class InvestMathTest {
    private var nextId = 1L

    private fun t(
        side: TradeSide,
        qty: Int,
        price: Int,
        fee: Int = 0,
        date: String = "2026-11-01",
        assetId: Long = 1,
        entryId: Long? = null,
    ) = TradeRow(
        id = nextId++,
        assetId = assetId,
        side = side,
        quantity = BigDecimal(qty),
        price = BigDecimal(price),
        fee = BigDecimal(fee),
        currency = "TRY",
        date = LocalDate.parse(date),
        source = TradeSource.CHAT,
        entryId = entryId,
    )

    private fun eq(
        expected: String,
        actual: BigDecimal,
    ) = assertEquals(expected, 0, BigDecimal(expected).compareTo(actual.setScale(6, RoundingMode.HALF_UP)))

    @Test fun averageCostBuyBuySellBuy() {
        val buys = listOf(t(TradeSide.BUY, 10, 100), t(TradeSide.BUY, 10, 200))
        eq("150", InvestMath.holding(buys, 2026).avgCost)
        val sold = buys + t(TradeSide.SELL, 5, 300, fee = 10, date = "2026-11-02")
        val h = InvestMath.holding(sold, 2026)
        eq("740", h.realized)
        eq("150", h.avgCost)
        eq("15", h.quantity)
        val again = sold + t(TradeSide.BUY, 5, 250, date = "2026-11-03")
        eq("175", InvestMath.holding(again, 2026).avgCost)
    }

    @Test fun realizedThisYearOnlyCountsYear() {
        val trades =
            listOf(
                t(TradeSide.BUY, 10, 100, date = "2025-01-01"),
                t(TradeSide.SELL, 5, 200, date = "2025-06-01"),
                t(TradeSide.SELL, 5, 300, date = "2026-02-01"),
            )
        val h = InvestMath.holding(trades, 2026)
        eq("1500", h.realized)
        eq("1000", h.realizedThisYear)
    }

    @Test fun aTradeListThatNeverGoesBelowZeroIsConsistent() {
        val buy = t(TradeSide.BUY, 10, 100, date = "2026-11-01")
        val sell = t(TradeSide.SELL, 6, 120, date = "2026-11-05")
        assertTrue(InvestMath.consistent(listOf(buy, sell)))
        assertFalse("removing the buy leaves the sell unbacked", InvestMath.consistent(listOf(sell)))
        assertFalse("shrinking the buy below the sell", InvestMath.consistent(listOf(buy.copy(quantity = BigDecimal(5)), sell)))
    }

    @Test fun cannotSellMoreThanHeld() {
        val trades = listOf(t(TradeSide.BUY, 30, 100))
        assertFalse(InvestMath.canSell(trades, BigDecimal(40), today))
        assertTrue(InvestMath.canSell(trades, BigDecimal(30), today))
    }

    @Test fun usdConversionNeedsRate() {
        assertNull(InvestMath.toTry(BigDecimal(10), "USD", null))
        eq("340", InvestMath.toTry(BigDecimal(10), "USD", BigDecimal(34))!!)
        eq("10", InvestMath.toTry(BigDecimal(10), "TRY", null)!!)
    }

    @Test fun gramGold() {
        val g = InvestMath.gramFromOunce(BigDecimal(2000), BigDecimal(34))
        eq(BigDecimal(2000 * 34).divide(BigDecimal("31.1035"), 6, RoundingMode.HALF_UP).toPlainString(), g)
        eq("1750", InvestMath.ceyrekFromGram(BigDecimal(1000)))
    }

    private val deposit =
        DepositRow(
            assetId = 9,
            principal = BigDecimal(66000),
            annualRate = BigDecimal(42),
            start = LocalDate.parse("2026-11-01"),
            end = LocalDate.parse("2026-12-03"),
            bank = "Ziraat",
            net = true,
        )

    @Test fun depositInterestStopsAtMaturity() {
        val full = BigDecimal(66000).add(BigDecimal(66000 * 0.42 * 32 / 365.0))
        eq(full.setScale(6, RoundingMode.HALF_UP).toPlainString(), InvestMath.depositValue(deposit, LocalDate.parse("2026-12-13")))
        eq(full.setScale(6, RoundingMode.HALF_UP).toPlainString(), InvestMath.depositMaturity(deposit))
        val half = BigDecimal(66000).add(BigDecimal(66000 * 0.42 * 16 / 365.0))
        eq(half.setScale(6, RoundingMode.HALF_UP).toPlainString(), InvestMath.depositValue(deposit, LocalDate.parse("2026-11-17")))
        eq("66000", InvestMath.depositValue(deposit, LocalDate.parse("2026-10-01")))
    }

    @Test fun emptyPortfolioNoDivision() {
        assertTrue(InvestMath.allocation(emptyMap()).isEmpty())
        assertTrue(InvestMath.allocation(mapOf(AssetClass.BIST to BigDecimal.ZERO)).isEmpty())
        val v = PortfolioView.build(emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), today, now)
        eq("0", v.totalTry)
        assertTrue(v.classes.isEmpty())
    }

    private val today = LocalDate.parse("2026-11-26")
    private val now = LocalDateTime.parse("2026-11-26T12:00")

    private fun price(
        assetId: Long,
        p: Int,
        currency: String,
        at: LocalDateTime = now,
    ) = PriceRow(id = assetId, assetId = assetId, at = at, price = BigDecimal(p), currency = currency, source = "x", origin = PriceOrigin.FEED)

    @Test fun usdAssetWithoutRateIsStaleNotZero() {
        val btc = AssetRow(id = 1, cls = AssetClass.CRYPTO, symbol = "BTC", name = "BTC", currency = "USD")
        val thy = AssetRow(id = 2, cls = AssetClass.BIST, symbol = "THYAO", name = "THYAO", currency = "TRY")
        val trades = listOf(t(TradeSide.BUY, 1, 50000, assetId = 1), t(TradeSide.BUY, 10, 300, assetId = 2))
        val v =
            PortfolioView.build(
                listOf(btc, thy),
                trades,
                emptyList(),
                listOf(price(1, 60000, "USD"), price(2, 320, "TRY")),
                emptyList(),
                emptyList(),
                emptyList(),
                today,
                now,
            )
        val crypto = v.classes.single { it.cls == AssetClass.CRYPTO }
        assertNull(crypto.assets.single().valueTry)
        assertTrue(crypto.hasStale)
        eq("3200", v.totalTry)
    }

    @Test fun rateComesFromHiddenUsdTryAsset() {
        val btc = AssetRow(id = 1, cls = AssetClass.CRYPTO, symbol = "BTC", name = "BTC", currency = "USD")
        val rate = AssetRow(id = 3, cls = AssetClass.COMMODITY, symbol = "USDTRY", name = "USDTRY", currency = "TRY", archived = true)
        val v =
            PortfolioView.build(
                listOf(btc, rate),
                listOf(t(TradeSide.BUY, 1, 50000, assetId = 1)),
                emptyList(),
                listOf(price(1, 100, "USD"), price(3, 34, "TRY")),
                emptyList(),
                emptyList(),
                emptyList(),
                today,
                now,
            )
        eq("3400", v.totalTry)
        assertEquals(listOf(AssetClass.CRYPTO), v.classes.map { it.cls })
    }

    @Test fun deviationFiveFromTarget() {
        assertEquals(8.0, InvestMath.deviation(28.0, 20)!!, 1e-9)
        assertNull(InvestMath.deviation(28.0, null))
    }

    @Test fun pendingEntryWithoutTrade() {
        val entry =
            EntryRow(
                id = 7,
                date = today,
                amount = 5000,
                kind = Kind.INVEST,
                categoryId = 1,
                note = "",
                method = "",
                source = EntrySource.CHAT,
                createdAt = 1,
                updatedAt = 1,
            )
        val asset = AssetRow(id = 1, cls = AssetClass.GOLD, symbol = "GRAM", name = "Gram", currency = "TRY")
        val without = PortfolioView.build(listOf(asset), emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), listOf(entry), today, now)
        assertEquals(listOf(7L), without.pendingEntries.map { it.id })
        val with =
            PortfolioView.build(
                listOf(asset),
                listOf(t(TradeSide.BUY, 1, 3000, entryId = 7)),
                emptyList(),
                emptyList(),
                emptyList(),
                emptyList(),
                listOf(entry),
                today,
                now,
            )
        assertTrue(with.pendingEntries.isEmpty())
    }

    // Review #1: a sell dated before the buys that cover it would drive the holding negative on replay.
    @Test fun backdatedSellBeforeItsBuyRejected() {
        val trades = listOf(t(TradeSide.BUY, 10, 300, date = "2026-11-26"))
        assertFalse(InvestMath.canSell(trades, BigDecimal(5), LocalDate.parse("2026-10-15")))
        assertTrue(InvestMath.canSell(trades, BigDecimal(5), LocalDate.parse("2026-11-26")))
    }

    @Test fun backdatedSellThatStarvesALaterSellRejected() {
        val trades = listOf(t(TradeSide.BUY, 10, 300, date = "2026-11-01"), t(TradeSide.SELL, 8, 320, date = "2026-11-20"))
        assertFalse(InvestMath.canSell(trades, BigDecimal(5), LocalDate.parse("2026-11-10")))
        assertTrue(InvestMath.canSell(trades, BigDecimal(2), LocalDate.parse("2026-11-10")))
    }

    // Review #2: a fund priced last evening is current the next morning (TEFAS publishes once, after the close).
    @Test fun fundPricedLastEveningNotStaleInTheMorning() {
        val fund = AssetRow(id = 1, cls = AssetClass.FUND, symbol = "TTE", name = "TTE", currency = "TRY")
        val v =
            PortfolioView.build(
                listOf(fund),
                listOf(t(TradeSide.BUY, 100, 2, assetId = 1)),
                emptyList(),
                listOf(price(1, 3, "TRY", at = LocalDateTime.parse("2026-11-25T19:00"))),
                emptyList(),
                emptyList(),
                emptyList(),
                today,
                LocalDateTime.parse("2026-11-26T10:00"),
            )
        assertFalse(v.classes.single().assets.single().stale)
    }

    // Review minor #1 (re-graded): a USD asset's realized profit is reported in TRY, converted with the rate.
    @Test fun usdRealizedConvertedToTry() {
        val btc = AssetRow(id = 1, cls = AssetClass.CRYPTO, symbol = "BTC", name = "BTC", currency = "USD")
        val rate = AssetRow(id = 3, cls = AssetClass.COMMODITY, symbol = "USDTRY", name = "USDTRY", currency = "TRY", archived = true)
        val v =
            PortfolioView.build(
                listOf(btc, rate),
                listOf(t(TradeSide.BUY, 2, 100, assetId = 1), t(TradeSide.SELL, 1, 150, assetId = 1)),
                emptyList(),
                listOf(price(1, 150, "USD"), price(3, 34, "TRY")),
                emptyList(),
                emptyList(),
                emptyList(),
                today,
                now,
            )
        eq("1700", v.classes.single().assets.single().realizedTry!!)
    }
}
