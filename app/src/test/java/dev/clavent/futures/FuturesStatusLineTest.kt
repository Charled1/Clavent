package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Test

/** H1: one line at the top of the Futures screen — real trades today against the limit, and open paper positions. */
class FuturesStatusLineTest {
    private fun position(
        id: String,
        kind: Kind,
        closedAt: Long? = null,
    ) = Position(
        id = id, kind = kind, proposalId = null, symbol = "BTCUSDT", side = Side.LONG, entry = 100.0, qty = 1.0, stop = 95.0,
        tp = 110.0, openedAt = 1L, lastCandleTime = 1L, closedAt = closedAt,
    )

    @Test fun countsOnlyOpenPaperAndExperimentPositions() {
        val positions =
            listOf(
                position("a", Kind.PAPER),
                position("b", Kind.EXPERIMENT),
                position("c", Kind.PAPER, closedAt = 5L),
                position("d", Kind.REAL),
            )
        assertEquals(FuturesStatus(demo = false, tradesToday = 0, limit = 1, paperOpen = 2), futuresStatus(false, 0, 1, positions))
    }

    @Test fun waitingOrdersDoNotCountAsOpen() {
        val order = position("waiting", Kind.PAPER).copy(pendingUntil = 200L)
        assertEquals(0, futuresStatus(false, 0, 1, listOf(order)).paperOpen)
        assertEquals(1, futuresStatus(false, 0, 1, listOf(order.copy(pendingUntil = null))).paperOpen)
    }

    @Test fun paperResultBelongsToTheCurrentPortfolioOnly() {
        val current = position("paper", Kind.PAPER, 100L).copy(portfolio = 50L, pnl = 4.0)
        val rows =
            listOf(
                current,
                current.copy(id = "experiment", kind = Kind.EXPERIMENT, pnl = -1.0),
                current.copy(id = "shadow", kind = Kind.SHADOW),
                current.copy(id = "old", portfolio = 0L),
                current.copy(id = "real", kind = Kind.REAL),
            )
        val state = futuresUiState(emptyList(), rows, emptyList(), emptyList(), 150L, paperResetAt = 50L)
        assertEquals(3.0, state.paperPnlToday, 0.001)
        assertEquals(4.0, state.realPnlToday, 0.001)
    }

    @Test fun unknownTradeCountStaysUnknown() {
        assertEquals(FuturesStatus(demo = true, tradesToday = null, limit = 1, paperOpen = 0), futuresStatus(true, null, 1, emptyList()))
    }
}
