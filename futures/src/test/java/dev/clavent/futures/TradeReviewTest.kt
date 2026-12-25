package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TradeReviewTest {
    private val source =
        Position(
            "initial", Kind.PAPER, "p0", "ABC", Side.LONG, 10.0, 1.0, 9.0, 12.0, 1L, 1L,
            closedAt = 20L, pnl = 2.0, r = 2.0, setup = "base", contextId = "A",
        )
    private val lesson = Lesson("l", "initial", Kind.PAPER, "ABC", "base", "", "", emptyList(), 30L, "", "A")
    private val later = source.copy(id = "next", proposalId = "p1", openedAt = 31L, closedAt = 42L)

    @Test fun comparisonUsesTwoEqualWindowsOfDistinctSettledDecisions() {
        val rows =
            (1..20).map {
                source.copy(id = "t$it", proposalId = "p$it", closedAt = 20L + it, r = if (it <= 10) -1.0 else 2.0)
            }
        val extras =
            listOf(
                later.copy(id = "duplicate", closedAt = 32L),
                later.copy(proposalId = "other", closedAt = 39L, contextId = "B"),
                later.copy(proposalId = "other", closedAt = 39L, portfolio = 9L),
                later.copy(reconciliationUnknown = true),
                later.copy(closedAt = 100L, side = Side.SHORT),
            )
        assertNull(TradeReview.recentComparison(rows.dropLast(1) + extras, 50L))
        val comparison = requireNotNull(TradeReview.recentComparison(rows.reversed() + extras, 50L))
        assertEquals(-1.0, comparison.previous.avgR, 0.0)
        assertEquals(2.0, comparison.recent.avgR, 0.0)
        assertNull(TradeReview.recentComparison(rows + later.copy(setup = "new"), 50L))
    }

    @Test fun digestUsesOnlyCurrentPortfolioAndRefusesIncompleteTotals() {
        val rows =
            listOf(
                source,
                later.copy(portfolio = 7L),
                later.copy(contextId = "B"),
                later.copy(kind = Kind.REAL, portfolio = 7L, pnl = 4.0),
                source.copy(closedAt = null, pendingUntil = 120L),
                source.copy(closedAt = null, unfilled = true),
            )
        val state = requireNotNull(digestState(rows, "A", 0L, 100L))
        assertEquals(2.0, state.paperPnlToday, 0.0)
        assertEquals(4.0, state.realPnlToday, 0.0)
        assertTrue(state.openPositions.isEmpty())
        assertNull(digestState(rows + later.copy(pnl = Double.NaN), "A", 0L, 100L))
        assertNull(digestState(rows + later.copy(reconciliationUnknown = true), "A", 0L, 100L))
        assertNull(digestState(rows, "C", 0L, 100L))
    }

    @Test fun historicalCostsRequireASimulatedFill() {
        val trade = PaperEngine.advance(source.copy(closedAt = null), listOf(Candle(10, 10.0, 13.0, 10.0, 12.0, 1.0)), 0.002)
        val gross = requireNotNull(TradeReview.paperGross(trade))
        assertEquals(2.0, gross, 1e-9)
        assertEquals(0.033, gross - trade.pnl!!, 1e-9)
        assertNull(TradeReview.paperGross(trade.copy(kind = Kind.REAL)))
        assertNull(TradeReview.paperGross(trade.copy(exitReason = ExitReason.MANUAL)))
        assertNull(TradeReview.paperGross(trade.copy(exit = null)))
    }

    @Test fun evidenceRejectsDuplicatesAndUnknownRealFills() {
        val duplicate = source.copy(id = "copy")
        val real = source.copy(id = "real", kind = Kind.REAL)
        assertEquals(1, Stats.combinedEvidence(listOf(source, duplicate)).trades)
        assertEquals(0, Stats.combinedEvidence(listOf(source, real.copy(reconciliationUnknown = true))).trades)
        assertEquals(0, Stats.combinedEvidence(listOf(source, real.copy(closedAt = null))).trades)
        assertEquals(0, Stats.combinedEvidence(listOf(source.copy(r = Double.NaN))).trades)
    }

    @Test fun sensitivityRemovesExactlyOneWinnerAndRejectsMixedAccounts() {
        val win = source.copy(pnl = 12.0)
        val loss = later.copy(pnl = -5.0)
        assertEquals(-5.0, TradeReview.pnlWithoutBestWin(listOf(win, loss))!!, 0.0)
        assertEquals(7.0, TradeReview.pnlWithoutBestWin(listOf(win, win.copy(id = "tie"), loss))!!, 0.0)
        assertNull(TradeReview.pnlWithoutBestWin(listOf(win, loss.copy(contextId = "B"))))
        assertNull(TradeReview.pnlWithoutBestWin(listOf(win, loss.copy(reconciliationUnknown = true))))
        assertNull(TradeReview.pnlWithoutBestWin(listOf(loss, win.copy(pnl = 0.0))))
    }

    @Test fun noComparableTradeIsDifferentFromZeroReturn() {
        val rows =
            listOf(
                source,
                later.copy(openedAt = 30L),
                later.copy(contextId = "B"),
                later.copy(kind = Kind.REAL),
                later.copy(side = Side.SHORT),
                later.copy(portfolio = 7L),
                later.copy(symbol = "XYZ"),
                later.copy(setup = "other"),
                later.copy(reconciliationUnknown = true),
                later.copy(r = Double.NaN),
                later.copy(pnl = null),
                later.copy(unfilled = true),
                later.copy(pendingUntil = 100L),
                later.copy(ruleBlocked = true),
                later.copy(proposalId = "p0"),
            )
        assertNull(TradeReview.followUp(lesson, rows))
        assertNull(TradeReview.followUp(lesson, listOf(later)))
        assertEquals(1, Lessons.evidence(lesson, listOf(source, source.copy(id = "wrong", contextId = "B"))).trades)
    }

    @Test fun eachProposalCountsOnceAndDrawdownFollowsClosingTime() {
        val loss = later.copy(id = "loss", proposalId = "p2", closedAt = 51L, pnl = -3.0, r = -1.5)
        val rows = listOf(loss, later, source, later.copy(id = "duplicate"))
        val stats = requireNotNull(TradeReview.followUp(lesson, rows))
        assertEquals(2, stats.trades)
        assertEquals(0.25, stats.avgR, 0.0)
        assertEquals(1.5, stats.maxDrawdownR, 0.0)
        assertEquals(-1.0, stats.pnl, 0.0)
    }

    @Test fun weeklyReviewKeepsAccountsAndOutcomesSeparate() {
        val rows = listOf(source, later.copy(contextId = "B"), later.copy(pnl = null), later.copy(closedAt = 90L))
        val report = TradeReview.weekly(rows, 50L, "A")
        assertTrue(report.contains("PAPER n=1 excluded=1 pnlUSDT=2.0"))
        assertTrue(report.contains("REAL n=0 excluded=0"))
        assertTrue(TradeReview.weekly(rows, 604_800_100L, "A").contains("PAPER n=0 excluded=0"))
    }
}
