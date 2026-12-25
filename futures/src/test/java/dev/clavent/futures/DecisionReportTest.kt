package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DecisionReportTest {
    private val trade =
        Position(
            "t", Kind.PAPER, "p", "BTCUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, 10L, 10L,
            closedAt = 20L, pnl = 5.0, r = 1.0, contextId = "A",
        )
    private val proposal =
        Proposal(
            "p", Source.CHAT, "BTCUSDT", Side.LONG, 100.0, 95.0, 110.0, 98.0, "a", "", emptyList(),
            mapOf("PRICE_VS_EMA20_PCT:H4" to 1.0), listOf("l"), 9L, 30L,
            GateResult(true, emptyList(), emptyList(), emptyList(), null), ProposalStatus.SKIPPED, "A",
        )
    private val lesson = Lesson("l", "other", Kind.PAPER, "BTCUSDT", "a", "", "", emptyList(), 8L, "", "A")

    @Test fun noDuplicateEvidenceOrHindsight() {
        val positions = listOf(trade, trade.copy(id = "dupe"), trade.copy(id = "unknown", pnl = null))

        fun report(at: Long) =
            requireNotNull(
                DecisionReport.build(positions, listOf(proposal), listOf(lesson.copy(createdAt = at)), Kind.PAPER, 30L),
            )
        assertEquals(1, report(8).above.trades)
        assertEquals(2, report(8).excluded)
        assertEquals(1, report(8).cited.trades)
        assertEquals(0, report(9).cited.trades)
        assertNull(DecisionReport.build(positions, listOf(proposal), emptyList(), Kind.PAPER, 15L))
        assertNull(DecisionReport.build(positions + trade.copy(contextId = "B"), listOf(proposal), emptyList(), Kind.PAPER, 30L))
        assertNull(DecisionReport.build(positions + trade.copy(portfolio = 3L), listOf(proposal), emptyList(), Kind.PAPER, 30L))
    }

    @Test fun shadowRowsNeverCountAsTradesOrExpiredSkips() {
        val shadow = trade.copy(kind = Kind.SHADOW, id = "s")

        fun report(status: ProposalStatus) =
            requireNotNull(
                DecisionReport.build(listOf(shadow, trade), listOf(proposal.copy(status = status)), emptyList(), Kind.PAPER, 30L),
            )
        assertEquals(1, report(ProposalStatus.SKIPPED).skipped.trades)
        assertEquals(1, report(ProposalStatus.SKIPPED).reviewed)
        assertEquals(0, report(ProposalStatus.EXPIRED).skipped.trades)
    }

    @Test fun marketSeriesRejectsGapsStaleQuotesAndInvalidRanges() {
        val step = Timeframe.H1.millis
        val bars = List(5) { Candle(it * step, 5.0, 6.0, 4.0, 5.0, 1.0) }

        fun valid(rows: List<Candle>) = validSeries(rows, Timeframe.H1, 5 * step)
        assertTrue(valid(bars))
        assertFalse(valid(bars.dropLast(1)))
        assertFalse(valid(bars.take(2) + bars.drop(3)))
        assertFalse(valid(bars.dropLast(1) + bars.last().copy(close = 7.0)))
        assertFalse(valid(bars.dropLast(1) + bars.last().copy(volume = Double.NaN)))
        assertFalse(valid(bars + bars.last()))
    }
}
