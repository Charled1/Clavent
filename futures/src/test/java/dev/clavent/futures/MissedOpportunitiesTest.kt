package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MissedOpportunitiesTest {
    private val minute = 60_000L
    private val p =
        Proposal(
            "p", Source.SCAN, "ABC", Side.LONG, 100.0, 96.0, 108.0, 97.0, "s", "", emptyList(), emptyMap(),
            emptyList(), minute, 2 * minute, GateResult(false, listOf(Finding("R8", ""), Finding("R1", "")), emptyList(), emptyList(), null),
            ProposalStatus.BLOCKED, "A", waitMinutes = 11,
        )
    private val trade =
        Position(
            "t", Kind.SHADOW, "p", "ABC", Side.LONG, 100.0, 1.0, 96.0, 108.0, minute, minute,
            closedAt = 2 * minute, r = 1.9, pnl = 7.6, exitReason = ExitReason.TP, contextId = "A",
        )

    private fun bar(
        i: Int,
        low: Double,
        high: Double,
    ) = Candle(i * minute, 101.0, high, low, 101.0, 100.0)

    @Test fun countsOneDecisionWithoutAssigningCausalityToIndividualBlocks() {
        val rows = listOf(trade, trade.copy(kind = Kind.PAPER), trade.copy(kind = Kind.REAL, contextId = "B"))
        val report = MissedOpportunities.report(rows, listOf(p), "A", 3 * minute)!!
        assertEquals("R1+R8", report.groups.single().reason)
        assertEquals(1, report.total.targets)
        assertEquals(1, report.total.missedWins)
        assertEquals(1, report.total.trades)
        assertNull(MissedOpportunities.report(rows + trade.copy(kind = Kind.REAL, closedAt = null), listOf(p), "A", 3 * minute))
        assertNull(MissedOpportunities.report(rows, listOf(p), "A", minute))
        assertNull(MissedOpportunities.report(rows, listOf(p), "A", 3 * minute, 1))
    }

    @Test fun betterLimitMayMissTheWholeMove() {
        val bars = listOf(bar(1, 99.5, 102.0), bar(2, 100.5, 109.0))
        val result = MissedOpportunities.compare(p, bars, 3 * minute, 0.001)!!
        assertEquals("TP", result.original.state)
        assertEquals("UNFILLED", result.improvedLimit.state)
        assertNull(result.improvedLimit.netR)
        assertEquals("OPEN", MissedOpportunities.compare(p, bars, 2 * minute, 0.001)!!.original.state)
    }

    @Test fun stopTakesPriorityAndUnknownOrderCannotCreateProfit() {
        val stop = MissedOpportunities.compare(p, listOf(bar(1, 94.0, 110.0)), 2 * minute, 0.001)!!
        assertEquals("STOP", stop.original.state)
        assertTrue(stop.improvedLimit.netR!! > stop.original.netR!!)
        val unclear = MissedOpportunities.compare(p, listOf(bar(1, 99.0, 109.0)), 2 * minute, 0.001)!!
        assertEquals("AMBIGUOUS", unclear.original.state)
        assertNull(MissedOpportunities.compare(p, listOf(bar(2, 99.0, 109.0)), 3 * minute, 0.001))
    }

    @Test fun shadowFollowsTimeExitWithoutRealOrders() {
        val shadow = trade.copy(closedAt = null, maxHoldMs = minute, pnl = null, r = null, exitReason = null)
        val closed = PaperEngine.manage(shadow, listOf(bar(2, 99.0, 102.0)), 2 * minute, 0.001)
        assertEquals(ExitReason.TIME, closed.exitReason)
        assertEquals(Kind.SHADOW, closed.kind)
    }
}
