package dev.clavent.futures

import dev.clavent.futures.Stats.distinctDecisions
import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sqrt

@Serializable
data class Excursion(val maeR: Double, val mfeR: Double)

/** Gross price distances. A moved stop or partial exit must never rescale past observations. */
internal fun Position.observe(price: Double?): Position {
    if (price == null || !price.isFinite() || price <= 0 || closedAt != null || pendingUntil != null || unfilled) return this
    val unit =
        initialRisk?.let { it / (originalQty ?: qty) }
            ?: if (kind != Kind.REAL && stopKnown) abs(entry - stop) else return this
    if (!unit.isFinite() || unit <= 0 || entry <= 0) return this
    val move = (price - entry) / unit * if (side == Side.LONG) 1 else -1
    if (!move.isFinite()) return this
    return copy(excursion = Excursion(maxOf(excursion?.maeR ?: 0.0, -move), maxOf(excursion?.mfeR ?: 0.0, move)))
}

internal fun Position.comparableTo(anchor: Position): Boolean =
    contextId == anchor.contextId && kind == anchor.kind && portfolio == anchor.portfolio &&
        side == anchor.side && symbol.equals(anchor.symbol, ignoreCase = true) &&
        setup.orEmpty().trim().equals(anchor.setup.orEmpty().trim(), ignoreCase = true) &&
        experiment == anchor.experiment && ruleBlocked == anchor.ruleBlocked

@Serializable
data class TradeMath(
    val trades: Int,
    val bayesWinRate: Double,
    val expectedShortfall95R: Double,
    val sortino: Double?,
    val profitFactor: Double?,
    val quarterKelly: Double?,
    val observed: Int,
    val meanMaeR: Double?,
    val meanMfeR: Double?,
    val observedWinners: Int,
    val winnerMaeP90R: Double?,
    val medianMfeR: Double?,
) {
    companion object {
        fun latest(
            positions: List<Position>,
            now: Long,
        ): Pair<Position, TradeMath>? {
            val anchor =
                positions.filter {
                    it.hasReviewableOutcome() && it.closedAt!! <= now && !it.contextId.isNullOrBlank() && !it.setup.isNullOrBlank()
                }.maxWithOrNull(compareBy<Position> { it.closedAt }.thenBy { it.openedAt }.thenBy { it.id }) ?: return null
            return anchor to forTrade(positions, anchor, now)
        }

        fun forTrade(
            positions: List<Position>,
            anchor: Position,
            now: Long,
        ): TradeMath {
            val rows =
                positions.filter { it.hasReviewableOutcome() && it.closedAt!! <= now && it.comparableTo(anchor) }
                    .sortedWith(compareBy<Position> { it.closedAt }.thenBy { it.openedAt }.thenBy { it.id }).distinctDecisions()
            require(rows.isNotEmpty())
            val rs = rows.map { it.r!! }.sorted()
            val losses = rs.filter { it < 0 }
            val wins = rs.filter { it > 0 }
            val tail = rs.size / 20.0
            val full = tail.toInt()
            val tailMean = (rs.take(full).sum() + rs[full] * (tail - full)) / tail
            val downside = sqrt(losses.sumOf { it * it } / rs.size)
            val observed = rows.mapNotNull { it.excursion }
            val adverse = observed.map { it.maeR }
            val favorable = observed.map { it.mfeR }.sorted()
            val winners = rows.filter { it.r!! > 0 }.mapNotNull { it.excursion?.maeR }.sorted()
            return TradeMath(
                trades = rs.size,
                bayesWinRate = (wins.size + 1.0) / (rs.size + 2.0),
                expectedShortfall95R = (-tailMean).coerceAtLeast(0.0),
                sortino = (rs.average() / downside).takeIf(Double::isFinite),
                profitFactor = (wins.sum() / -losses.sum()).takeIf(Double::isFinite),
                quarterKelly = if (rs.size >= Stats.MIN_TRADES && losses.isNotEmpty() && wins.isNotEmpty()) kelly(rs) / 4 else null,
                observed = observed.size,
                meanMaeR = adverse.average().takeIf(Double::isFinite),
                meanMfeR = favorable.average().takeIf(Double::isFinite),
                observedWinners = winners.size,
                winnerMaeP90R = winners.takeIf { it.size >= SetupScorecard.MIN_TRADES }?.let { it[(9 * it.size - 1) / 10] },
                medianMfeR = favorable.takeIf { it.size >= SetupScorecard.MIN_TRADES }?.let { (it[(it.size - 1) / 2] + it[it.size / 2]) / 2 },
            )
        }

        /** Maximise sample mean log(1 + fR) on the solvent interval. Diagnostic only. */
        private fun kelly(rs: List<Double>): Double {
            if (rs.sum() <= 0) return 0.0
            var low = 0.0
            var high = minOf(1.0, -1.0 / rs.first())
            repeat(48) {
                val mid = (low + high) / 2
                if (rs.sumOf { it / (1 + mid * it) } > 0) low = mid else high = mid
            }
            return low
        }
    }
}
