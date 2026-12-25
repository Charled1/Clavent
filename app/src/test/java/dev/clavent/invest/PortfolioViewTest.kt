package dev.clavent.invest

import dev.clavent.invest.db.AssetRow
import dev.clavent.invest.db.PriceOrigin
import dev.clavent.invest.db.PriceRow
import dev.clavent.invest.db.TradeRow
import dev.clavent.invest.db.TradeSide
import dev.clavent.invest.db.TradeSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate
import java.time.LocalDateTime

/**
 * G1 verified ORTA O-11: selling everything archives the asset, and the yearly realized total
 * was summed over the visible (non-archived) views only — profit from a fully sold position
 * vanished from the year's result the moment it closed.
 */
class PortfolioViewTest {
    private val today = LocalDate.parse("2026-11-26")
    private val now = LocalDateTime.parse("2026-11-26T12:00")

    private fun trade(
        id: Long,
        assetId: Long,
        side: TradeSide,
        qty: String,
        price: String,
        date: String,
    ) = TradeRow(
        id = id,
        assetId = assetId,
        side = side,
        quantity = BigDecimal(qty),
        price = BigDecimal(price),
        fee = BigDecimal.ZERO,
        currency = "TRY",
        date = LocalDate.parse(date),
        source = TradeSource.CHAT,
        entryId = null,
    )

    private fun build(
        assets: List<AssetRow>,
        trades: List<TradeRow>,
    ) = PortfolioView.build(assets, trades, emptyList(), emptyList(), emptyList(), emptyList(), emptyList(), today, now)

    @Test fun moneyMarketFundsAreNotAnInvestment() {
        val gold = AssetRow(id = 1, cls = AssetClass.GOLD, symbol = "GRAM", name = "GRAM", currency = "TRY")
        val market = AssetRow(id = 2, cls = AssetClass.FUND, symbol = "TI1", name = "İŞ PORTFÖY PARA PİYASASI (TL) FONU", currency = "TRY")
        val stock = market.copy(id = 3, symbol = "AFT", name = "Ak Portföy Yabancı Hisse Senedi Fonu")
        val coded = market.copy(id = 4, symbol = "FIL", name = "FIL")
        val assets = listOf(gold, market, stock, coded)
        val trades =
            assets.flatMap { listOf(trade(it.id * 10, it.id, TradeSide.BUY, "10", "100", "2026-11-01"), trade(it.id * 10 + 1, it.id, TradeSide.SELL, "5", "120", "2026-11-10")) }
        val quotes =
            assets.map {
                PriceRow(assetId = it.id, at = now, price = BigDecimal(200), currency = "TRY", source = "test", origin = PriceOrigin.FEED)
            }

        fun view(funds: CashFunds) = PortfolioView.build(assets, trades, emptyList(), quotes, emptyList(), emptyList(), emptyList(), today, now, funds)
        val v = view(CashFunds(pocket = "FIL"))
        assertEquals(listOf("GRAM", "AFT"), v.classes.flatMap { it.assets }.map { it.asset.symbol })
        assertEquals(listOf("TI1", "FIL"), v.cash.map { it.asset.symbol })
        assertEquals(0, BigDecimal(2000).compareTo(v.totalTry))
        assertEquals(0, BigDecimal(1000).compareTo(v.costTry))
        assertEquals(0, BigDecimal(200).compareTo(v.realizedThisYear))
        assertEquals(50.0, v.classes.single { it.cls == AssetClass.FUND }.share, 0.01)

        // The user's word beats the kind, both ways.
        val said = view(CashFunds(pocket = "FIL", places = mapOf("FIL" to true, "TI1" to true, "AFT" to false)))
        assertEquals(listOf("AFT"), said.cash.map { it.asset.symbol })
        assertEquals(0, BigDecimal(3000).compareTo(said.totalTry))
    }

    @Test fun aMoneyMarketFundIsReadOffItsTitle() {
        listOf("İŞ PORTFÖY PARA PİYASASI (TL) FONU", "PARA PIYASASI FONU", "Akbank PPF").forEach { assertTrue(it, CashFunds.isMarket(it)) }
        listOf("FIL", "Kira Sertifikası Fonu", "PPFX").forEach { assertFalse(it, CashFunds.isMarket(it)) }
        assertEquals("İş Portföy Para Piyasası (TL) Fonu", CashFunds.title("İŞ PORTFÖY PARA  PİYASASI (TL) FONU"))
    }

    @Test fun budgetLinkOnlyFundsAnActualPurchase() {
        assertTrue(validBudgetLink(TradeSource.BUDGET, TradeSide.BUY, 1))
        assertFalse(validBudgetLink(TradeSource.BUDGET, TradeSide.BUY, null))
        assertFalse(validBudgetLink(TradeSource.CHAT, TradeSide.SELL, 1))
        assertFalse(validBudgetLink(TradeSource.BUDGET, TradeSide.BUY, 0))
    }

    @Test fun missingRateCannotMakeATryQuoteLookLikePureProfit() {
        val asset = AssetRow(id = 1, cls = AssetClass.CRYPTO, symbol = "BTC", name = "BTC", currency = "USD")
        val trades = listOf(trade(1, 1, TradeSide.BUY, "1", "10", today.toString()).copy(currency = "USD"))
        val quote =
            PriceRow(
                assetId = 1,
                at = now,
                price = BigDecimal(420),
                currency = "TRY",
                source = "test",
                origin = PriceOrigin.FEED,
            )
        val rate = asset.copy(id = 2, cls = AssetClass.COMMODITY, symbol = PortfolioView.USDTRY, currency = "TRY", archived = true)

        fun priced(rows: List<PriceRow>) = PortfolioView.build(listOf(asset, rate), trades, emptyList(), rows, emptyList(), emptyList(), emptyList(), today, now)
        val missing = priced(listOf(quote))
        assertTrue(missing.incompleteValue)
        assertEquals(0, missing.totalTry.signum())
        val stale = priced(listOf(quote, quote.copy(assetId = 2, price = BigDecimal(40), at = now.minusDays(3))))
        assertFalse(stale.incompleteValue)
        assertTrue(stale.classes.single().hasStale)
        assertEquals(0, stale.totalTry.subtract(stale.costTry).compareTo(BigDecimal(20)))
    }

    @Test fun anUnpricedHoldingIsUnknownNotWorthZero() {
        val priced = AssetRow(id = 1, cls = AssetClass.BIST, symbol = "THYAO", name = "THYAO", currency = "TRY")
        val unpriced = priced.copy(id = 2, symbol = "ASELS")
        val trades = listOf(1L, 2L).map { trade(it, it, TradeSide.BUY, "1", "100", today.toString()) }
        val quote =
            PriceRow(
                assetId = 1,
                at = now,
                price = BigDecimal(120),
                currency = "TRY",
                source = "test",
                origin = PriceOrigin.FEED,
            )
        val none = build(listOf(priced, unpriced), trades)
        assertTrue(none.unknownValue && none.classes.single().unknown)
        val some = PortfolioView.build(listOf(priced, unpriced), trades, emptyList(), listOf(quote), emptyList(), emptyList(), emptyList(), today, now)
        assertFalse(some.unknownValue || some.classes.single().unknown)
        assertTrue(some.incompleteValue && some.classes.single().partial)
        // The unpriced 100 TL cost must not read as a loss.
        assertEquals(0, BigDecimal(20).compareTo(some.totalTry.subtract(some.costTry)))
        assertFalse(build(emptyList(), emptyList()).unknownValue)
    }

    @Test fun realizedThisYearKeepsProfitFromFullySoldArchivedAssets() {
        val soldOut = AssetRow(id = 1, cls = AssetClass.BIST, symbol = "THYAO", name = "THYAO", currency = "TRY", archived = true)
        val stillHeld = AssetRow(id = 2, cls = AssetClass.GOLD, symbol = "GRAM", name = "Gram", currency = "TRY")
        val rateAsset = AssetRow(id = 3, cls = AssetClass.COMMODITY, symbol = PortfolioView.USDTRY, name = "USDTRY", currency = "TRY", archived = true)
        val view =
            build(
                listOf(soldOut, stillHeld, rateAsset),
                listOf(
                    trade(1, 1, TradeSide.BUY, "10", "100", "2026-01-05"),
                    // +300, then archived
                    trade(2, 1, TradeSide.SELL, "10", "130", "2026-03-01"),
                    trade(3, 2, TradeSide.BUY, "5", "3000", "2026-02-01"),
                    // +400, still held
                    trade(4, 2, TradeSide.SELL, "2", "3200", "2026-04-01"),
                ),
            )
        assertEquals(0, BigDecimal("700").compareTo(view.realizedThisYear))
        // The closed position stays out of the display; only its profit survives.
        assertFalse(view.classes.flatMap { it.assets }.any { it.asset.symbol == "THYAO" })
    }

    @Test fun realizedThisYearIgnoresLastYearsSalesOfArchivedAssets() {
        val soldOut = AssetRow(id = 1, cls = AssetClass.BIST, symbol = "THYAO", name = "THYAO", currency = "TRY", archived = true)
        val view =
            build(
                listOf(soldOut),
                listOf(
                    trade(1, 1, TradeSide.BUY, "10", "100", "2025-01-05"),
                    trade(2, 1, TradeSide.SELL, "10", "130", "2025-03-01"),
                ),
            )
        assertEquals(0, BigDecimal.ZERO.compareTo(view.realizedThisYear))
        assertTrue(view.classes.isEmpty())
    }
}
