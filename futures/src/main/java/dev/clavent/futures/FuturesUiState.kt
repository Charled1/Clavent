package dev.clavent.futures

import java.time.YearMonth

data class WatchlistTrend(
    val symbol: String,
    val trend: Trend?,
)

data class FuturesUiState(
    val realPnlToday: Double,
    val paperPnlToday: Double,
    val monthlyPnl: Double,
    val monthlyWinRate: Double,
    val activeProposal: Proposal?,
    val activeCard: Card?,
    val proposalExpired: Boolean,
    val canApprove: Boolean,
    val watchlistSummary: List<WatchlistTrend>,
    val openPositions: List<Position>,
)

fun futuresUiState(
    proposals: List<Proposal>,
    positions: List<Position>,
    cards: List<Card>,
    watchlist: List<MarketSnapshot>,
    now: Long,
    month: YearMonth = YearMonth.from(TradingDay.dayOf(now)),
    contextId: String? = null,
    paperResetAt: Long? = null,
): FuturesUiState {
    val today = TradingDay.dayOf(now)
    val scopedPositions = if (contextId == null) positions else positions.filter { it.contextId == contextId }
    val scopedProposals = if (contextId == null) proposals else proposals.filter { it.contextId == contextId }
    val scopedCards =
        if (contextId == null) {
            cards
        } else {
            cards.filter { it.contextId == contextId }
        }
    val closed = scopedPositions.filter { it.closedAt != null }
    val pnlClosed = closed.filter { !it.reconciliationUnknown && it.pnl != null }
    val realToday = pnlClosed.filter { it.kind == Kind.REAL && TradingDay.dayOf(it.closedAt!!) == today }
    val paperToday =
        pnlClosed.filter {
            (it.kind == Kind.PAPER || it.kind == Kind.EXPERIMENT) &&
                (paperResetAt == null || it.portfolio == paperResetAt) &&
                TradingDay.dayOf(it.closedAt!!) == today
        }
    val realMonth = pnlClosed.filter { it.kind == Kind.REAL && YearMonth.from(TradingDay.dayOf(it.closedAt!!)) == month }
    val realMonthWithR =
        closed.filter {
            it.kind == Kind.REAL && !it.reconciliationUnknown && it.r != null && YearMonth.from(TradingDay.dayOf(it.closedAt!!)) == month
        }
    val active = scopedProposals.maxByOrNull { it.createdAt }
    val expired = active != null && now >= active.expiresAt
    return FuturesUiState(
        realPnlToday = realToday.sumOf { it.pnl ?: 0.0 },
        paperPnlToday = paperToday.sumOf { it.pnl ?: 0.0 },
        monthlyPnl = realMonth.sumOf { it.pnl ?: 0.0 },
        monthlyWinRate =
            if (realMonthWithR.isEmpty()) {
                0.0
            } else {
                realMonthWithR.count { it.r!! > 0.0 }.toDouble() / realMonthWithR.size * 100.0
            },
        activeProposal = active,
        activeCard = scopedCards.firstOrNull(),
        proposalExpired = expired,
        canApprove = active != null && active.status == ProposalStatus.OPEN && active.gate.go && !expired,
        watchlistSummary = watchlist.map { WatchlistTrend(it.symbol, it.trend4h) },
        openPositions = scopedPositions.filter { it.closedAt == null }.sortedByDescending { it.openedAt },
    )
}

/** Omit the snapshot if a relevant fill is unresolved. A partial sum would look final. */
fun digestState(
    positions: List<Position>,
    contextId: String,
    portfolio: Long,
    now: Long,
): FuturesUiState? {
    if (contextId.isBlank()) return null
    val today = TradingDay.dayOf(now)
    val rows =
        positions.filter {
            it.contextId == contextId && (it.kind == Kind.REAL || it.portfolio == portfolio) &&
                !it.unfilled && it.pendingUntil == null && (it.closedAt == null || TradingDay.dayOf(it.closedAt) == today)
        }
    if (rows.isEmpty() ||
        rows.any {
            it.reconciliationUnknown || it.openedAt > now ||
                (it.closedAt != null && (it.closedAt !in it.openedAt..now || it.pnl?.isFinite() != true))
        }
    ) {
        return null
    }
    return futuresUiState(emptyList(), rows, emptyList(), emptyList(), now)
}
