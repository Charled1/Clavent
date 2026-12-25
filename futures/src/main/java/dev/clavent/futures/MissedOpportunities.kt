package dev.clavent.futures

import kotlinx.serialization.Serializable
import kotlin.math.abs

@Serializable
data class MissedGroup(
    val reason: String,
    val trades: Int,
    val targets: Int,
    val stops: Int,
    val missedWins: Int,
    val avoidedLosses: Int,
    val avgR: Double,
)

@Serializable
data class MissedReport(val total: MissedGroup, val groups: List<MissedGroup>, val recentIds: List<String>)

@Serializable
data class EntryOutcome(val entry: Double, val state: String, val netR: Double? = null)

@Serializable
data class EntryComparison(val minutes: Int, val original: EntryOutcome, val improvedLimit: EntryOutcome)

object MissedOpportunities {
    private const val MONTH = 30L * 24 * 3600000
    private const val MINUTE = 60000L

    internal fun eligible(p: Proposal): Boolean {
        if (p.status !in setOf(ProposalStatus.SKIPPED, ProposalStatus.BLOCKED, ProposalStatus.EXPIRED)) return false
        if (p.gate.blocks.any { it.rule in setOf("INPUT", "LEVEL", "SYMBOL", "PRICE", "RULE") }) return false
        if (listOf(p.entry, p.stop, p.tp).any { !it.isFinite() || it <= 0 }) return false
        return if (p.side == Side.LONG) p.stop < p.entry && p.entry < p.tp else p.tp < p.entry && p.entry < p.stop
    }

    /** Each decision is counted once. Co-occurring blocks form one group, never independent evidence. */
    fun report(
        positions: List<Position>,
        proposals: List<Proposal>,
        context: String,
        now: Long,
        portfolio: Long? = null,
    ): MissedReport? {
        val scoped = positions.filter { it.contextId == context }
        val real = scoped.filter { it.kind == Kind.REAL }.mapNotNull { it.proposalId }.toSet()
        val ideas =
            proposals.filter {
                it.contextId == context && it.id !in real && eligible(it) && it.createdAt in (now - MONTH)..now
            }.associateBy { it.id }
        val rows =
            scoped.filter {
                it.kind in setOf(Kind.PAPER, Kind.SHADOW) && it.experiment == null &&
                    (portfolio == null || it.portfolio == portfolio) && it.hasReviewableOutcome() && it.closedAt!! <= now
            }.mapNotNull { trade ->
                val p = ideas[trade.proposalId] ?: return@mapNotNull null
                if (p.symbol != trade.symbol || p.side != trade.side || trade.openedAt < p.createdAt) return@mapNotNull null
                trade to p
            }.sortedByDescending { it.first.closedAt }.distinctBy { it.second.id }
        if (rows.isEmpty()) return null

        fun group(
            reason: String,
            trades: List<Position>,
        ) = MissedGroup(
            reason,
            trades.size,
            trades.count { it.exitReason == ExitReason.TP },
            trades.count { it.exitReason == ExitReason.STOP },
            trades.count { it.r!! > 0 },
            trades.count { it.r!! < 0 },
            trades.map { it.r!! }.average(),
        )
        val groups =
            rows.groupBy { (_, p) ->
                p.gate.blocks.map { it.rule }.distinct().sorted().joinToString("+").ifEmpty { p.status.name }
            }.map { (reason, pairs) -> group(reason, pairs.map { it.first }) }
                .sortedWith(compareByDescending<MissedGroup> { it.trades }.thenBy { it.reason })
        return MissedReport(group("ALL", rows.map { it.first }), groups.take(12), rows.take(5).map { it.second.id })
    }

    /** Controlled fixed-exit comparison, in units of the ORIGINAL risk for the same base quantity. */
    fun compare(
        p: Proposal,
        minutes: List<Candle>,
        now: Long,
        fee: Double,
    ): EntryComparison? {
        if (!eligible(p) || fee < 0 || !fee.isFinite()) return null
        val start = p.createdAt / MINUTE * MINUTE
        val bars = minutes.filter { it.openTime >= start && it.openTime + MINUTE <= now }.sortedBy { it.openTime }.take(1000)
        if (bars.isEmpty() ||
            bars.withIndex().any { (i, b) ->
                b.openTime != start + i * MINUTE || b.low <= 0 || !b.high.isFinite() || b.open !in b.low..b.high || b.close !in b.low..b.high
            }
        ) {
            return null
        }
        val risk = abs(p.entry - p.stop)
        val long = p.side == Side.LONG
        val end = p.createdAt + p.waitMs

        fun replay(price: Double): EntryOutcome {
            var filled = false
            for (bar in bars) {
                val partial = bar.openTime < p.createdAt
                val high = if (partial) bar.close else bar.high
                val low = if (partial) bar.close else bar.low
                val target = if (long) high >= p.tp else low <= p.tp
                val stopped = if (long) low <= p.stop else high >= p.stop
                if (!filled) {
                    if (bar.openTime + MINUTE > end) return EntryOutcome(price, "UNFILLED")
                    val touch = if (long) low <= price else high >= price
                    if (!touch && target) return EntryOutcome(price, "UNFILLED")
                    if (!touch) continue
                    filled = true
                    // A target before the touch is not evidence of a win. A stop beyond the limit counts first.
                    if (!stopped && target && !partial && (if (long) bar.open > price else bar.open < price)) {
                        return EntryOutcome(price, "AMBIGUOUS")
                    }
                }
                if (!stopped && !target) continue
                val exit =
                    if (stopped) {
                        if (partial) {
                            p.stop
                        } else if (long) {
                            minOf(p.stop, bar.open)
                        } else {
                            maxOf(p.stop, bar.open)
                        }
                    } else {
                        p.tp
                    }
                val net = PaperEngine.simulate(price, exit, 1.0, p.side, fee).pnl
                return EntryOutcome(price, if (stopped) "STOP" else "TP", net / risk)
            }
            return EntryOutcome(
                price,
                if (filled) {
                    "OPEN"
                } else if (bars.last().openTime + MINUTE >= end) {
                    "UNFILLED"
                } else {
                    "WAITING"
                },
            )
        }
        return EntryComparison(bars.size, replay(p.entry), replay(p.entry + (p.stop - p.entry) * 0.25))
    }
}
