package dev.clavent.invest

import dev.clavent.budget.EntrySource
import dev.clavent.budget.Kind
import dev.clavent.budget.db.EntryRow
import dev.clavent.invest.db.AssetRow
import dev.clavent.invest.db.DepositRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigDecimal
import java.time.LocalDate

class InvestRulesTest {
    private val today = LocalDate.parse("2026-11-26")
    private val empty = PortfolioView(BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, emptyList(), emptyList(), emptyList())
    private val h = Holding(BigDecimal.ONE, BigDecimal.ONE, BigDecimal.ZERO, BigDecimal.ZERO)

    private fun cls(
        share: Double,
        target: Int?,
        assets: List<AssetView> = emptyList(),
        c: AssetClass = AssetClass.GOLD,
    ) = ClassView(c, BigDecimal(100), BigDecimal(100), share, target, target?.let { share - it }, assets, assets.any { it.stale })

    private fun deposit(end: LocalDate): AssetView {
        val d = DepositRow(9, BigDecimal(1000), BigDecimal(40), today.minusDays(30), end, "Ziraat", true)
        return AssetView(AssetRow(9, AssetClass.DEPOSIT, "DEP-1", "Ziraat", "TRY"), h, null, BigDecimal(1000), BigDecimal(1000), false, d)
    }

    private fun asset(stale: Boolean) = AssetView(AssetRow(1, AssetClass.BIST, "THYAO", "THYAO", "TRY"), h, null, BigDecimal.ONE, BigDecimal.ONE, stale, null)

    @Test fun deviationAtFiveTriggers() {
        assertTrue(InvestRules.evaluate(empty.copy(classes = listOf(cls(25.0, 20))), emptyMap(), today).single() is Rule.Deviation)
        assertTrue(InvestRules.evaluate(empty.copy(classes = listOf(cls(24.9, 20))), emptyMap(), today).isEmpty())
        assertTrue(InvestRules.evaluate(empty.copy(classes = listOf(cls(14.0, 20))), emptyMap(), today).single() is Rule.Deviation)
        assertTrue(InvestRules.evaluate(empty.copy(classes = listOf(cls(50.0, null))), emptyMap(), today).isEmpty())
    }

    @Test fun maturityWithinThreeDays() {
        fun rules(end: LocalDate) = InvestRules.evaluate(empty.copy(classes = listOf(cls(0.0, null, listOf(deposit(end)), AssetClass.DEPOSIT))), emptyMap(), today)
        assertTrue(rules(today.plusDays(3)).single() is Rule.Maturity)
        assertTrue(rules(today.plusDays(4)).isEmpty())
        assertTrue(rules(today.minusDays(2)).single() is Rule.Maturity)
    }

    @Test fun staleAndMove() {
        val v = empty.copy(classes = listOf(cls(0.0, null, listOf(asset(true)), AssetClass.BIST)))
        assertEquals(listOf(1L), (InvestRules.evaluate(v, emptyMap(), today).single() as Rule.Stale).assetIds)
        val fresh = empty.copy(classes = listOf(cls(0.0, null, listOf(asset(false)), AssetClass.BIST)))
        assertTrue(InvestRules.evaluate(fresh, mapOf(1L to 5.0), today).single() is Rule.Move)
        assertTrue(InvestRules.evaluate(fresh, mapOf(1L to -5.2), today).single() is Rule.Move)
        assertTrue(InvestRules.evaluate(fresh, mapOf(1L to 4.9), today).isEmpty())
    }

    @Test fun pendingEntry() {
        val e = EntryRow(7, today, 3000, Kind.INVEST, 1, "", "", EntrySource.CHAT, 1, 1)
        assertEquals(listOf(7L), (InvestRules.evaluate(empty.copy(pendingEntries = listOf(e)), emptyMap(), today).single() as Rule.Pending).entryIds)
    }

    @Test fun emptyViewNoRules() {
        assertTrue(InvestRules.evaluate(empty, emptyMap(), today).isEmpty())
    }

    // Review #3: while an asset has no TRY value the shares are wrong, so no deviation alert is raised.
    @Test fun noDeviationWhileAnAssetIsUnpriced() {
        val unpriced = AssetView(AssetRow(2, AssetClass.CRYPTO, "BTC", "BTC", "USD"), h, null, null, BigDecimal.ZERO, true, null)
        val view = empty.copy(classes = listOf(cls(80.0, 40), cls(0.0, 20, listOf(unpriced), AssetClass.CRYPTO)))
        assertTrue(InvestRules.evaluate(view, emptyMap(), today).none { it is Rule.Deviation })
    }
}
