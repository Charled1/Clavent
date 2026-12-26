package dev.clavent.futures

import dev.clavent.futures.Stats.distinctDecisions
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sqrt

@Serializable
enum class RankReason { SELECTED, LOWER, SAMPLE, DEPTH, REGIME, EDGE, EXPIRED, INACTIVE }

@Serializable
data class OpportunityScore(
    val reason: RankReason,
    val samples: Int = 0,
    val evidence: Kind? = null,
    val regime: MarketRegime = MarketRegime.UNKNOWN,
    val estimatedNetR: Double? = null,
    val uncertaintyR: Double? = null,
    val costR: Double? = null,
    val scoreR: Double? = null,
    val place: Int? = null,
) {
    companion object {
        /** Finished trades of the same kind that real money asks for. */
        const val ENOUGH = SetupScorecard.MIN_TRADES
    }
}

internal data class ScanOffer(val proposal: Proposal, val regime: MarketRegime, val automatic: Boolean)

internal object OpportunityRanking {
    /** A conservative comparison of completed decisions. Paper never replaces the same real decision. */
    fun score(
        offer: ScanOffer,
        history: List<Position>,
        portfolio: Long,
        quote: BookQuote?,
        now: Long,
    ): OpportunityScore {
        val p = offer.proposal
        val regime = offer.regime
        val empty = OpportunityScore(RankReason.INACTIVE, regime = regime)
        if (!p.gate.go || p.source != Source.SCAN || p.status != ProposalStatus.SKIPPED || p.strategyId != null ||
            p.contextId.isNullOrBlank() || p.setup.isBlank() || p.createdAt > now
        ) {
            return empty
        }
        if (now >= p.expiresAt) return empty.copy(reason = RankReason.EXPIRED)
        val size = p.gate.sizing ?: return empty
        if (size.risk <= 0 || size.notional <= 0 || !size.netRr.isFinite() || size.netRr <= 0) return empty
        val account = history.filter { it.contextId == p.contextId }
        val realIds = account.filter { it.kind == Kind.REAL }.mapNotNull { it.proposalId }.toSet()
        val known =
            account.filter {
                it.symbol == p.symbol && it.side == p.side && it.setup?.trim().equals(p.setup.trim(), true) &&
                    it.hasReviewableOutcome() && it.closedAt!! <= p.createdAt && it.proposalId != p.id &&
                    (it.kind == Kind.REAL || (it.kind == Kind.PAPER && !it.ruleBlocked && it.portfolio == portfolio && it.proposalId !in realIds))
            }.sortedByDescending { it.closedAt }.distinctDecisions()
        val real = known.filter { it.kind == Kind.REAL }
        val kind = if (real.size >= SetupScorecard.MIN_TRADES) Kind.REAL else Kind.PAPER
        val sample = known.filter { it.kind == kind }.take(100)
        val base = empty.copy(samples = sample.size, evidence = kind)
        if (sample.size < SetupScorecard.MIN_TRADES) return base.copy(reason = RankReason.SAMPLE)
        val counter = (regime == MarketRegime.UP && p.side == Side.SHORT) || (regime == MarketRegime.DOWN && p.side == Side.LONG)
        if (counter || regime == MarketRegime.UNKNOWN) return base.copy(reason = RankReason.REGIME)
        if (quote == null || quote.symbol != p.symbol || now - quote.snapshotAt !in 0..60_000L ||
            quote.requestedUsdt < size.notional || minOf(quote.buy.filledShare, quote.sell.filledShare) < 0.999999
        ) {
            return base.copy(reason = RankReason.DEPTH)
        }
        val distance = abs(p.entry - p.stop)
        val carry = p.management?.let { it.fundingBps8h * it.holdMinutes / 480.0 } ?: 0.0
        val friction = (quote.spreadBps + quote.buy.impactBps + quote.sell.impactBps + carry) * p.entry / 10000 / distance
        // One R is the way to the stop alone, as in the results it is compared with.
        val unit = size.qty * distance
        val fee = size.fees / unit
        val reward = size.reward / unit
        val totalCost = fee + friction
        if (!totalCost.isFinite() || totalCost < 0) return base.copy(reason = RankReason.DEPTH)
        // Historical R already includes fees. Bound upside at this plan's reward and charge only additional stress.
        val returns = sample.map { minOf(it.r!!, reward) }
        val mean = returns.average()
        val se = sqrt(returns.sumOf { (it - mean) * (it - mean) } / (returns.size - 1) / returns.size)
        val win = (returns.count { it > 0 } + 1.0) / (returns.size + 2)
        val planned = win * reward - (1 - win) * (1 + fee) - friction
        val net = minOf(mean - friction, planned)
        val penalty =
            when (regime) {
                MarketRegime.SHOCK -> 0.25
                MarketRegime.RANGE -> 0.10
                else -> 0.0
            }
        val score = net - se - penalty
        if (!score.isFinite()) return base.copy(reason = RankReason.EDGE)
        return base.copy(
            reason = if (score > 0) RankReason.LOWER else RankReason.EDGE,
            estimatedNetR = net,
            uncertaintyR = se,
            costR = totalCost,
            scoreR = score,
        )
    }

    fun rank(scores: Map<String, OpportunityScore>): Map<String, OpportunityScore> {
        val out = scores.toMutableMap()
        scores.entries.filter { it.value.reason == RankReason.LOWER && (it.value.scoreR ?: 0.0) > 0 }
            .sortedWith(compareByDescending<Map.Entry<String, OpportunityScore>> { it.value.scoreR }.thenBy { it.key })
            .forEachIndexed { index, (symbol, row) ->
                out[symbol] = row.copy(place = index + 1, reason = if (index == 0) RankReason.SELECTED else RankReason.LOWER)
            }
        return out
    }
}

/** Only a completed pass may turn one saved, non-actionable idea into an actionable proposal. */
internal suspend fun Futures.rankScan(
    offers: List<ScanOffer>,
    stillScanning: () -> Boolean,
): Map<String, OpportunityScore> {
    if (offers.isEmpty() || !stillScanning()) return emptyMap()
    val books =
        offers.associate { offer ->
            val p = offer.proposal
            val size = p.gate.sizing?.notional
            val book =
                if (size != null && size > 0 && clock() < p.expiresAt && stillScanning()) {
                    try {
                        publicMarket.bookQuote(p.symbol, size, null)
                    } catch (_: BinanceError) {
                        null
                    }
                } else {
                    null
                }
            p.symbol to book
        }
    val history = store.positions()
    val portfolio = paperResetAt()
    return client.withSnapshot { scoped, context ->
        if (offers.any { it.proposal.contextId != context || store.proposal(it.proposal.id) != it.proposal }) {
            return@withSnapshot offers.associate { it.proposal.symbol to OpportunityScore(RankReason.INACTIVE) }
        }
        val now = clock()
        val scores =
            offers.associate { offer ->
                val p = offer.proposal
                val usable = stillScanning() && p.contextId == context && store.proposal(p.id) == p
                p.symbol to
                    if (usable) {
                        OpportunityRanking.score(offer, history, portfolio, books[p.symbol], now)
                    } else {
                        OpportunityScore(RankReason.INACTIVE)
                    }
            }
        val ranked = OpportunityRanking.rank(scores)
        val winner = offers.singleOrNull { ranked[it.proposal.symbol]?.reason == RankReason.SELECTED } ?: return@withSnapshot ranked
        val p = winner.proposal
        if (!stillScanning() || store.proposal(p.id) != p || clock() >= p.expiresAt) return@withSnapshot scores
        val open = p.copy(status = ProposalStatus.OPEN)
        store.saveProposal(open)
        if (winner.automatic && autoEntryEnabled(context)) {
            executor.executeScan(open, scoped) { stillScanning() && autoEntryEnabled(it) }
        }
        if (store.proposal(p.id)?.status == ProposalStatus.OPEN) onProposal(open)
        ranked
    }
}
