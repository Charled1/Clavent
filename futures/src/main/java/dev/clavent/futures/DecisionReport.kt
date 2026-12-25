package dev.clavent.futures

import dev.clavent.futures.Stats.distinctDecisions

/** Observations at proposal time, never inferred from the chart visible today. */
data class DecisionReport(
    val reviewed: Int,
    val excluded: Int,
    val above: Summary,
    val below: Summary,
    val cited: Summary,
    val skipped: Summary,
) {
    companion object {
        private const val MONTH_MS = 30L * 24 * 60 * 60_000

        fun build(
            positions: List<Position>,
            proposals: List<Proposal>,
            lessons: List<Lesson>,
            kind: Kind,
            now: Long,
        ): DecisionReport? {
            if (kind != Kind.REAL && kind != Kind.PAPER) return null
            val account = positions.map { it.contextId }.distinct().singleOrNull()?.takeIf(String::isNotBlank) ?: return null
            val byId = proposals.filter { it.contextId == account }.associateBy { it.id }
            val learned = lessons.filter { it.contextId == account }.associateBy { it.id }
            val settled = positions.filter { it.closedAt?.let { t -> t > now - MONTH_MS && t <= now } == true }
            val candidates = settled.filter { it.kind == kind }
            if (kind == Kind.PAPER && candidates.map { it.portfolio }.distinct().size > 1) return null

            fun matched(rows: List<Position>) =
                rows.filter { it.hasReviewableOutcome() }
                    .sortedWith(compareBy<Position> { it.closedAt }.thenBy { it.id })
                    .mapNotNull { trade ->
                        val proposal = byId[trade.proposalId] ?: return@mapNotNull null
                        if (proposal.createdAt > trade.openedAt || proposal.symbol != trade.symbol ||
                            proposal.side != trade.side
                        ) {
                            return@mapNotNull null
                        }
                        trade to proposal
                    }
            val rows = matched(candidates).filter { !it.first.ruleBlocked && it.first.experiment == null }
            val skipped =
                matched(settled.filter { it.kind == Kind.SHADOW })
                    .filter { it.second.status == ProposalStatus.SKIPPED }.map { it.first }.distinctDecisions()
            val known = rows.map { it.first }.distinctDecisions()
            if (candidates.isEmpty() && skipped.isEmpty()) return null

            fun distance(trade: Position) =
                byId[trade.proposalId]?.indicators?.get("PRICE_VS_EMA20_PCT:H4")
                    ?.takeIf { it.isFinite() } ?: 0.0
            val cited =
                known.filter { trade ->
                    val proposal = byId.getValue(requireNotNull(trade.proposalId))
                    proposal.lessonsUsed.any { id ->
                        val lesson = learned[id]
                        lesson != null && lesson.createdAt < proposal.createdAt && lesson.tradeId != trade.id
                    }
                }
            return DecisionReport(
                known.size,
                candidates.size - known.size,
                Stats.summary(known.filter { distance(it) > 0 }),
                Stats.summary(known.filter { distance(it) < 0 }),
                Stats.summary(cited),
                Stats.summary(skipped),
            )
        }
    }
}
