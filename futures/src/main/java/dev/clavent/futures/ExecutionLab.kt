package dev.clavent.futures

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.sqrt

@Serializable
data class ExecutionScenario(
    val name: String,
    val attempted: Int,
    val missed: Int,
    val partial: Int,
    val avgFilledShare: Double,
    val avgNetRPerAttempt: Double,
    val worstR: Double,
    val commissionR: Double,
    val fundingR: Double,
    val frictionR: Double,
)

@Serializable
data class BookFill(val averagePrice: Double, val filledShare: Double, val impactBps: Double)

@Serializable
data class BookQuote(
    val symbol: String,
    val snapshotAt: Long,
    val requestedUsdt: Double,
    val bid: Double,
    val ask: Double,
    val spreadBps: Double,
    val buy: BookFill,
    val sell: BookFill,
    val fundingBps8h: Double?,
    val imbalance10: Double? = null,
)

@Serializable
data class ExecutionGap(
    /** Signals that were traded both ways. */
    val pairs: Int,
    val simulatedAvgR: Double,
    val actualAvgR: Double,
    val differenceR: Double,
    /** Signals whose real order was sent and never filled, and what the simulation made of them. */
    val unfilled: Int = 0,
    val unfilledSimulatedAvgR: Double? = null,
    /** Per signal, with an unfilled one earning nothing: the difference that counts. */
    val differencePerSignalR: Double = differenceR,
)

/** One signal traded both ways, in units of risk. [real] is null when the real order waited its time without a fill. */
data class SignalPair(val strategyId: String, val at: Long, val virtual: Double, val real: Double?)

object ExecutionLab {
    const val SIZE = 1000.0

    /** Walk both sides for the same base quantity at the midpoint. Never extrapolate beyond visible depth. */
    fun quote(
        symbol: String,
        at: Long,
        size: Double,
        bids: List<Pair<Double, Double>>,
        asks: List<Pair<Double, Double>>,
        funding: Double?,
    ): BookQuote {
        val bid = bids.firstOrNull()?.first ?: throw BinanceError.BadData()
        val ask = asks.firstOrNull()?.first ?: throw BinanceError.BadData()
        if (bid >= ask || size <= 0 || !size.isFinite()) throw BinanceError.BadData()
        val mid = (bid + ask) / 2
        val requested = size / mid

        fun walk(
            levels: List<Pair<Double, Double>>,
            direction: Int,
        ): BookFill {
            var total = 0.0
            var qty = 0.0
            var previous = levels.first().first
            for ((price, available) in levels) {
                if (!price.isFinite() || !available.isFinite() || price <= 0 || available <= 0 || (price - previous) * direction < 0) {
                    throw BinanceError.BadData()
                }
                val take = minOf(requested - qty, available)
                total += take * price
                qty += take
                if (qty >= requested) break
                previous = price
            }
            val average = total / qty
            return BookFill(average, (qty / requested).coerceAtMost(1.0), abs(average / levels.first().first - 1) * 10000)
        }

        fun depth(rows: List<Pair<Double, Double>>) =
            rows.take(10).sumOf { (price, qty) ->
                if (!price.isFinite() || !qty.isFinite() || price <= 0 || qty <= 0) throw BinanceError.BadData()
                price * qty
            }
        val buyDepth = depth(bids)
        val sellDepth = depth(asks)
        val imbalance = (buyDepth - sellDepth) / (buyDepth + sellDepth)
        return BookQuote(symbol, at, size, bid, ask, (ask - bid) / mid * 10000, walk(asks, 1), walk(bids, -1), funding, imbalance.takeIf(Double::isFinite))
    }

    /** Sensitivity on the same practice decisions. The prior bar is the sole source of liquidity assumptions. */
    fun scenarios(
        trades: List<StrategyTrade>,
        markets: List<Bars>,
        fee: Double,
    ): List<ExecutionScenario> {
        val bySymbol = markets.associateBy { it.symbol }
        val samples =
            trades.mapNotNull { trade ->
                val bars = bySymbol[trade.symbol] ?: return@mapNotNull null
                val i = bars.time.binarySearch(trade.entryAt)
                if (!trade.counts || trade.exit == null || i <= 0 || trade.entry == trade.stop) return@mapNotNull null
                trade to bars.candles[i - 1]
            }
        if (samples.isEmpty()) return emptyList()
        return listOf("LIQUIDITY", "OUTAGE", "CRASH").map { name ->
            var missed = 0
            var partial = 0
            var filled = 0.0
            var commission = 0.0
            var funding = 0.0
            var friction = 0.0
            val results =
                samples.map { (trade, prior) ->
                    val shock = name == "CRASH"
                    val range = ((prior.high - prior.low) / prior.close).coerceIn(0.0, 0.25)
                    val depth = prior.volume * prior.close * if (shock) 0.0001 else 0.001
                    // A reproducible 10% outage over entry timestamps, shared by simultaneous signals.
                    val offline = name == "OUTAGE" && kotlin.random.Random(trade.entryAt).nextInt(10) == 0
                    val share = if (offline || !depth.isFinite()) 0.0 else (depth / SIZE).coerceIn(0.0, 1.0)
                    if (share == 0.0) {
                        missed++
                        return@map 0.0
                    }
                    if (share < 1) partial++
                    filled += share
                    val direction = if (trade.side == Side.LONG) 1 else -1
                    val entry = trade.entry
                    val unit = abs(entry - trade.stop)
                    val exit =
                        if (shock) {
                            val gap = entry * (1 - direction * 0.05)
                            if (direction > 0) minOf(gap, trade.stop, trade.exit!!) else maxOf(gap, trade.stop, trade.exit!!)
                        } else {
                            trade.exit!!
                        }
                    val hours = (trade.exitAt!! - trade.entryAt).coerceAtLeast(0) / 3600000.0
                    val halfSpread = (0.00005 + range * 0.01) * if (shock) 4 else 1
                    val impact = range * 0.05 * sqrt(share * SIZE / depth)
                    val delay = range * if (name == "OUTAGE") 0.2 else 0.02
                    val scale = share / unit
                    val costs = (entry + exit) * (halfSpread + impact + delay) * scale
                    val fees = (entry + exit) * fee / 2 * (if (shock) 1.5 else 1.0) * scale
                    val carry = entry * (if (shock) 0.0005 else 0.0001 + range * 0.001) * hours / 8 * scale
                    commission += fees
                    funding += carry
                    friction += costs
                    (exit - entry) * direction * scale - fees - carry - costs
                }
            val n = samples.size
            ExecutionScenario(name, n, missed, partial, filled / n, results.average(), results.min(), commission / n, funding / n, friction / n)
        }
    }

    /** Oldest first. The good trades that ran away are part of it, or the difference would look smaller than it is. */
    fun pairs(
        trades: List<StrategyTrade>,
        positions: List<Position>,
        proposals: List<Proposal>,
        context: String,
    ): List<SignalPair> {
        val signals = trades.filter { it.counts }.associateBy { it.id }
        val proposed = proposals.filter { it.contextId == context }.associateBy { it.id }
        val filled =
            positions.filter { it.kind == Kind.REAL && it.contextId == context && it.hasReviewableOutcome() }
                .mapNotNull { p ->
                    val proposal = proposed[p.proposalId] ?: return@mapNotNull null
                    val signal = signals[proposal.signalId] ?: return@mapNotNull null
                    if (signal.strategyId != proposal.strategyId || signal.symbol != p.symbol || signal.side != p.side) return@mapNotNull null
                    signal to p.r!!
                }.distinctBy { it.first.id }
        val traded = positions.filter { it.kind == Kind.REAL && it.contextId == context }.mapNotNull { it.proposalId }.toSet()
        val missed =
            proposed.values.filter { it.status == ProposalStatus.EXPIRED && it.pendingUntil != null && it.id !in traded }
                .mapNotNull { p -> signals[p.signalId]?.takeIf { it.strategyId == p.strategyId && it.symbol == p.symbol && it.side == p.side } }
                .distinctBy { it.id }.filter { signal -> filled.none { it.first.id == signal.id } }
        return (filled.map { SignalPair(it.first.strategyId, it.first.entryAt, it.first.r, it.second) } + missed.map { SignalPair(it.strategyId, it.entryAt, it.r, null) })
            .sortedBy { it.at }
    }

    fun gap(
        trades: List<StrategyTrade>,
        positions: List<Position>,
        proposals: List<Proposal>,
        context: String,
    ): ExecutionGap? {
        val (filled, missed) = pairs(trades, positions, proposals, context).partition { it.real != null }
        if (filled.isEmpty()) return null
        val sim = filled.map { it.virtual }.average()
        val real = filled.map { it.real!! }.average()
        return ExecutionGap(
            pairs = filled.size,
            simulatedAvgR = sim,
            actualAvgR = real,
            differenceR = real - sim,
            unfilled = missed.size,
            unfilledSimulatedAvgR = missed.takeIf { it.isNotEmpty() }?.map { it.virtual }?.average(),
            differencePerSignalR = (filled.sumOf { it.real!! - it.virtual } - missed.sumOf { it.virtual }) / (filled.size + missed.size),
        )
    }
}
