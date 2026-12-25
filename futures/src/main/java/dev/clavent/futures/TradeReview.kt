package dev.clavent.futures

import dev.clavent.futures.Stats.distinctDecisions

/** Only completed, reconciled trades can support a quantitative conclusion. */
fun Position.hasReviewableOutcome(): Boolean =
    closedAt != null && closedAt >= openedAt && pendingUntil == null && !unfilled && !reconciliationUnknown &&
        pnl?.isFinite() == true && r?.isFinite() == true

/** Descriptive outcomes only. A similar trade does not prove that a lesson caused its result. */
object TradeReview {
    private const val WEEK_MS = 7L * 24 * 60 * 60 * 1000

    /** Evidence for the analyst. A level difference alone cannot establish why a trade lost money. */
    internal fun reviewEvidence(
        p: Position,
        proposal: Proposal?,
    ): String {
        if (!p.hasReviewableOutcome()) return ""
        val plan =
            proposal?.takeIf {
                it.id == p.proposalId && it.contextId == p.contextId && it.symbol == p.symbol && it.side == p.side
            }
        return buildString {
            append(" heldMinutes=").append((p.closedAt!! - p.openedAt) / 60_000L)
            append(" entry=").append(p.entry)
            if (p.kind == Kind.REAL) append(" syncedFundingNet=").append(p.fundingNet).append(" syncedCommissionNet=").append(p.commissionNet)
            p.maxHoldMs?.let { append(" strategyMaxHoldMs=").append(it) }
            p.excursion?.let { append(" observedMaeR=").append(it.maeR).append(" observedMfeR=").append(it.mfeR) }
            p.exit?.takeIf { it.isFinite() }?.let { append(" exitPrice=").append(it) }
            if (plan != null && plan.entry > 0) {
                append(" plannedEntry=").append(plan.entry)
                append(" plannedStop=").append(plan.stop)
                append(" plannedTarget=").append(plan.tp)
                val direction = if (p.side == Side.LONG) 1 else -1
                append(" adverseEntryBps=").append(direction * (p.entry / plan.entry - 1) * 10_000)
                if (p.stopKnown) append(" lastStop=").append(p.stop)
                if (p.tpKnown) append(" lastTarget=").append(p.tp)
            }
            p.management?.let {
                append(" management=first:").append(it.first).append(",second:").append(it.second).append(",trim:").append(it.trim)
                append(",trail_atr:").append(it.trailAtr).append(",weak_closes:").append(it.weakCloses)
                append(",hold_minutes:").append(it.holdMinutes).append(" partsTaken=").append(p.planStep)
            }
            if (p.r!! < -1.0) append(" lossBeyondOneR=true")
        }
    }

    /** Derive historical friction from the stored net, never retroactively apply current fee settings. */
    fun paperGross(position: Position): Double? {
        if (position.kind == Kind.REAL || position.management != null || !position.hasReviewableOutcome()) return null
        val price =
            when (position.exitReason) {
                ExitReason.STOP -> position.stop
                ExitReason.TP -> position.tp
                else -> return null
            }
        val side = if (position.side == Side.LONG) 1.0 else -1.0
        if (position.exit != price * (1.0 - side * PaperEngine.SLIPPAGE)) return null
        if (position.qty <= 0 || price <= 0 || position.entry <= 0) return null
        val gross = (price - position.entry) * side * position.qty
        return gross.takeIf { it.isFinite() && it >= position.pnl!! }
    }

    data class Comparison(val latest: Position, val previous: Summary, val recent: Summary)

    /** Anchor on the latest decision, never search older setups for a more interesting result. */
    fun recentComparison(
        positions: List<Position>,
        now: Long,
    ): Comparison? {
        val ordered =
            positions.filter { it.hasReviewableOutcome() && it.closedAt!! <= now }
                .sortedWith(compareBy<Position> { it.closedAt }.thenBy { it.openedAt }.thenBy { it.id })
        val anchor = ordered.lastOrNull() ?: return null
        if (anchor.setup.isNullOrBlank()) return null
        if (anchor.contextId.isNullOrBlank()) return null
        val size = SetupScorecard.MIN_TRADES
        val matches = ordered.filter { it.comparableTo(anchor) }.distinctDecisions().takeLast(size * 2)
        if (matches.size < size * 2) return null
        return Comparison(anchor, Stats.summary(matches.take(size)), Stats.summary(matches.takeLast(size)))
    }

    /** Sensitivity to a single winner, in USDT. Undefined without a winner and a second observation. */
    fun pnlWithoutBestWin(positions: List<Position>): Double? {
        val known = positions.filter { it.hasReviewableOutcome() }
        if (known.size < 2 || known.map { it.kind to it.contextId }.distinct().size != 1) return null
        val best = known.indices.maxBy { known[it].pnl!! }
        if (known[best].pnl!! <= 0.0) return null
        return known.indices.filter { it != best }.sumOf { known[it].pnl!! }
    }

    fun followUp(
        lesson: Lesson,
        positions: List<Position>,
    ): Summary? {
        val source =
            positions.firstOrNull {
                it.id == lesson.tradeId && it.contextId == lesson.contextId && it.kind == lesson.kind &&
                    it.hasReviewableOutcome() && it.closedAt!! <= lesson.createdAt
            } ?: return null
        val setup = source.setup?.takeIf(String::isNotBlank)?.trim() ?: lesson.setup.trim()
        val later =
            positions.filter {
                it.hasReviewableOutcome() && it.openedAt > lesson.createdAt &&
                    it.contextId == source.contextId && it.kind == source.kind && it.side == source.side &&
                    it.symbol.equals(source.symbol, ignoreCase = true) &&
                    it.setup.orEmpty().trim().equals(setup, ignoreCase = true) &&
                    it.portfolio == source.portfolio && it.experiment == source.experiment &&
                    it.ruleBlocked == source.ruleBlocked && it.id != source.id &&
                    (source.proposalId == null || source.proposalId != it.proposalId)
            }.sortedWith(compareBy<Position> { it.closedAt }.thenBy { it.id })
                .distinctDecisions()
        return later.takeIf { it.isNotEmpty() }?.let(Stats::summary)
    }

    /** A rolling seven-day window by close time, with no account or strategy-kind pooling. */
    fun weekly(
        positions: List<Position>,
        now: Long,
        contextId: String?,
    ): String =
        listOf(Kind.REAL, Kind.PAPER, Kind.EXPERIMENT).joinToString("\n") { kind ->
            val closed =
                positions.filter {
                    it.contextId == contextId && it.kind == kind &&
                        it.closedAt?.let { at -> at > now - WEEK_MS && at <= now } == true && !it.unfilled
                }
            val known = closed.filter { it.hasReviewableOutcome() }
            val counts = "$kind n=${known.size} excluded=${closed.size - known.size}"
            if (known.isEmpty()) {
                counts
            } else {
                val stats = Stats.summary(known)
                "$counts pnlUSDT=${stats.pnl} avgR=${stats.avgR} maxDrawdownR=${stats.maxDrawdownR} winFraction=${stats.winRate}" +
                    " pnlWithoutBestWinUSDT=${pnlWithoutBestWin(known) ?: "n/a"}"
            }
        }
}
