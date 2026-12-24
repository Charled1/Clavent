package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.YearMonth

class FuturesUiStateTest {
    private val now = Instant.parse("2026-11-26T12:00:00Z").toEpochMilli()

    private fun proposal(
        id: String = "p1",
        status: ProposalStatus = ProposalStatus.OPEN,
        expiresAt: Long = now + 60_000,
        go: Boolean = true,
        contextId: String? = null,
    ) = Proposal(
        id,
        Source.CHAT,
        "BTCUSDT",
        Side.LONG,
        100.0,
        95.0,
        110.0,
        94.0,
        "trend",
        "reason",
        emptyList(),
        emptyMap(),
        emptyList(),
        now - 1_000,
        expiresAt,
        GateResult(go, if (go) emptyList() else listOf(Finding("R8b", "blocked")), emptyList(), emptyList(), null),
        status,
        contextId = contextId,
    )

    private fun position(
        id: String,
        kind: Kind,
        pnl: Double,
        closedAt: Long? = now - 1_000,
        contextId: String? = null,
    ) = Position(
        id,
        kind,
        null,
        "BTCUSDT",
        Side.LONG,
        100.0,
        1.0,
        95.0,
        110.0,
        now - 10_000,
        now - 2_000,
        closedAt = closedAt,
        exit = if (closedAt == null) null else 100.0 + pnl,
        exitReason = if (closedAt == null) null else ExitReason.MANUAL,
        pnl = if (closedAt == null) null else pnl,
        r = if (closedAt == null) null else pnl / 5.0,
        contextId = contextId,
    )

    private fun snapshot(
        symbol: String,
        trend: Trend,
    ) = MarketSnapshot(symbol, 100.0, 100.0, 101.0, 0.5, 1.0, 100.5, trend, 1.0, 0.01)

    @Test fun `no active proposal shows watchlist summary`() {
        val state =
            futuresUiState(
                proposals = emptyList(),
                positions = emptyList(),
                cards = emptyList(),
                watchlist = listOf(snapshot("BTCUSDT", Trend.UP), snapshot("ETHUSDT", Trend.DOWN)),
                now = now,
            )
        assertNull(state.activeProposal)
        assertFalse(state.canApprove)
        assertEquals(listOf("BTCUSDT", "ETHUSDT"), state.watchlistSummary.map { it.symbol })
        assertEquals(listOf(Trend.UP, Trend.DOWN), state.watchlistSummary.map { it.trend })
    }

    @Test fun `paper pnl is a separate line and never in real pnl`() {
        val state =
            futuresUiState(
                proposals = emptyList(),
                positions =
                    listOf(
                        position("real", Kind.REAL, 10.0),
                        position("paper", Kind.PAPER, 7.0),
                        position("experiment", Kind.EXPERIMENT, -2.0),
                    ),
                cards = emptyList(),
                watchlist = emptyList(),
                now = now,
            )
        assertEquals(10.0, state.realPnlToday, 1e-9)
        assertEquals(5.0, state.paperPnlToday, 1e-9)
        assertEquals(10.0, state.monthlyPnl, 1e-9)
    }

    @Test fun `ui pnl and proposals are scoped to account context`() {
        val state =
            futuresUiState(
                proposals = listOf(proposal(id = "current", contextId = "ctx"), proposal(id = "other", contextId = "other")),
                positions =
                    listOf(
                        position("current", Kind.REAL, 10.0, contextId = "ctx"),
                        position("other", Kind.REAL, 100.0, contextId = "other"),
                    ),
                cards = listOf(Card.NewRule("current-card", "L1", "ctx"), Card.NewRule("other-card", "L2", "other")),
                watchlist = emptyList(),
                now = now,
                contextId = "ctx",
            )
        assertEquals(10.0, state.monthlyPnl, 1e-9)
        assertEquals("current", state.activeProposal?.id)
        assertEquals("current-card", state.activeCard?.id)
    }

    @Test fun `monthly win rate is expressed as percent`() {
        val state =
            futuresUiState(
                proposals = emptyList(),
                positions = listOf(position("win", Kind.REAL, 10.0), position("loss", Kind.REAL, -5.0)),
                cards = emptyList(),
                watchlist = emptyList(),
                now = now,
            )
        assertEquals(50.0, state.monthlyWinRate, 1e-9)
    }

    @Test fun `pnl does not require a known initial risk`() {
        val state =
            futuresUiState(
                proposals = emptyList(),
                positions =
                    listOf(
                        position("known", Kind.REAL, 10.0),
                        position("unknown-r", Kind.REAL, 5.0).copy(r = null),
                    ),
                cards = emptyList(),
                watchlist = emptyList(),
                now = now,
            )
        assertEquals(15.0, state.monthlyPnl, 1e-9)
        assertEquals(100.0, state.monthlyWinRate, 1e-9)
    }

    @Test fun `blocked proposal has no approve action`() {
        val state =
            futuresUiState(
                proposals = listOf(proposal(status = ProposalStatus.BLOCKED, go = false)),
                positions = emptyList(),
                cards = emptyList(),
                watchlist = emptyList(),
                now = now,
            )
        assertEquals("p1", state.activeProposal?.id)
        assertFalse(state.canApprove)
    }

    @Test fun `expired proposal shows expired`() {
        val state =
            futuresUiState(
                proposals = listOf(proposal(expiresAt = now)),
                positions = emptyList(),
                cards = emptyList(),
                watchlist = emptyList(),
                now = now,
                month = YearMonth.of(2026, 11),
            )
        assertEquals("p1", state.activeProposal?.id)
        assertTrue(state.proposalExpired)
        assertFalse(state.canApprove)
    }
}
