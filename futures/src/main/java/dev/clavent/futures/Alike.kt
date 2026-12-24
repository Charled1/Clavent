package dev.clavent.futures

import kotlin.math.abs
import kotlin.math.sqrt

/** A past trade like the one proposed, its result in units of risk and what it paid on the way. */
data class AlikeTrade(
    /** After every cost that was charged. */
    val net: Double,
    /** Commission, slippage and funding inside [net], each as a positive cost. */
    val commission: Double,
    val slippage: Double,
    val funding: Double,
    /** Only the virtual copy was filled: the real order waited its time while the price ran away. */
    val unfilled: Boolean,
)

/** Which costs a look at past trades counts. All of them are what the app itself counts. */
data class Counted(
    val commission: Boolean = true,
    val slippage: Boolean = true,
    val funding: Boolean = true,
    /** Leaves out the trades a real order would have missed. */
    val unfilled: Boolean = true,
)

/** What the past says about an idea once it is doubted: as if [doubt] more trades had made nothing at all. */
data class Belief(
    val trades: Int,
    /** The plain average, before any doubt. */
    val seen: Double,
    val avg: Double,
    val error: Double,
) {
    /** How likely the idea gains on average. */
    val gains: Double get() = Luck.below(avg / error)
}

object Alike {
    /** Closed trades of the same setup and side as [proposal], a real one before its virtual copy: what the gate counts. */
    fun of(
        proposal: Proposal,
        positions: List<Position>,
        proposals: List<Proposal>,
        portfolio: Long,
        fee: Double,
    ): List<AlikeTrade> {
        val sources = proposals.associateBy { it.id }
        val real = positions.filter { it.kind == Kind.REAL }.mapNotNull { it.proposalId }.toSet()
        return Expectation.alike(positions, proposal.contextId, proposal.setup, proposal.side, portfolio).map { p ->
            val source = sources[p.proposalId]
            val missed = p.kind == Kind.PAPER && p.proposalId !in real && source?.status == ProposalStatus.EXPIRED && source.pendingUntil != null
            val risk = p.initialRisk ?: (p.qty * abs(p.entry - p.stop))
            val worth = (p.entry + (p.exit ?: p.entry)) * (p.originalQty ?: p.qty)
            val unit = if (risk > 0) worth / risk else 0.0
            AlikeTrade(
                net = p.r!!,
                commission = unit * fee / 2,
                // A real price is what was paid; what it slipped is not recorded.
                slippage = if (p.kind == Kind.PAPER) unit * PaperEngine.SLIPPAGE else 0.0,
                funding = if (risk > 0) -p.fundingNet / risk else 0.0,
                unfilled = missed,
            )
        }
    }

    fun results(
        trades: List<AlikeTrade>,
        counted: Counted,
    ): List<Double> =
        trades.filter { !(counted.unfilled && it.unfilled) }.map {
            it.net + (if (counted.commission) 0.0 else it.commission) + (if (counted.slippage) 0.0 else it.slippage) +
                if (counted.funding) 0.0 else it.funding
        }

    fun belief(
        rs: List<Double>,
        doubt: Int,
    ): Belief? {
        val seen = Spread.of(rs) ?: return null
        val n = rs.size
        val error = Spread.deviation(rs) / sqrt((n + doubt).toDouble())
        return if (error <= 0) null else Belief(n, seen.avg, seen.avg * n / (n + doubt), error)
    }
}
