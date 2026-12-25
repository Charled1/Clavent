package dev.clavent.futures

import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt

/** How coins moved in the last week: each one's usual day, its share of Bitcoin's moves, and how much two go together. */
class Moves(
    /** A usual day's move as a fraction of the price. */
    val day: Map<String, Double>,
    /** The move of a coin for each percent Bitcoin moves; a coin without it is not shown in the Bitcoin question. */
    val bitcoin: Map<String, Double>,
    private val links: Map<Set<String>, Double>,
) {
    /** From -1 to 1; null when their candles do not say. */
    fun link(
        a: String,
        b: String,
    ): Double? = if (a == b) 1.0 else links[setOf(a, b)]

    companion object {
        const val BITCOIN = "BTCUSDT"

        /** [bars] are hourly candles, Bitcoin's among them. */
        fun of(bars: List<Bars>): Moves {
            val moves = bars.associate { it.symbol to returns(it) }
            val btc = moves[BITCOIN]
            return Moves(
                day = moves.mapValues { (_, r) -> spread(r.values) * sqrt(HOURS) }.filterValues { it.isFinite() && it > 0 },
                bitcoin =
                    moves.mapNotNull { (symbol, r) -> btc?.let { share(r, it) }?.let { symbol to it } }.toMap(),
                links = StrategyDiagnostics.links(bars, 0L, Long.MAX_VALUE).associate { setOf(it.first, it.second) to it.correlation },
            )
        }

        private const val HOURS = 24.0
        private const val MIN_BARS = 30

        private fun returns(bars: Bars): Map<Long, Double> =
            (1 until bars.size).filter { bars.time[it] - bars.time[it - 1] == bars.timeframe.millis }
                .associate { bars.time[it] to bars.close[it] / bars.close[it - 1] - 1 }.filterValues { it.isFinite() }

        private fun spread(values: Collection<Double>): Double {
            if (values.size < MIN_BARS) return Double.NaN
            val mean = values.average()
            return sqrt(values.sumOf { (it - mean) * (it - mean) } / (values.size - 1))
        }

        private fun share(
            coin: Map<Long, Double>,
            btc: Map<Long, Double>,
        ): Double? {
            val times = coin.keys.intersect(btc.keys)
            if (times.size < MIN_BARS) return null
            val mx = times.sumOf { btc.getValue(it) } / times.size
            val my = times.sumOf { coin.getValue(it) } / times.size
            val xx = times.sumOf { (btc.getValue(it) - mx) * (btc.getValue(it) - mx) }
            val xy = times.sumOf { (btc.getValue(it) - mx) * (coin.getValue(it) - my) }
            return (xy / xx).takeIf { it.isFinite() }
        }
    }
}

/** Four thousand invented days, each trade run by its own plan. */
class NextDay(
    /** From worst to best. */
    val results: List<Double>,
    /** How often every stop was hit on the same day. */
    val allStopped: Double,
) {
    /** The average of the worst day in twenty. */
    val badDay: Double get() = results.take((results.size / BAD).coerceAtLeast(1)).average()

    /** Results up to this one belong to the worst twentieth. */
    val badBelow: Double get() = results[results.size / BAD]

    private companion object {
        const val BAD = 20
    }
}

/** Open trades seen as one (ADR-0103). Pure; the numbers a screen shows, the gate has its own in [SameBet]. */
object Together {
    /** What the trade moves on a usual day, below zero when it gains from a fall. Null when the coin's days are unknown. */
    fun swing(
        t: PlanPlay,
        moves: Moves,
    ): Double? = moves.day[t.position.symbol]?.let { t.sign * t.position.qty * t.now * it }

    /** How many separate ideas the trades are worth: as many as there are when nothing links them, one when all move alike. */
    fun ideas(
        trades: List<PlanPlay>,
        moves: Moves,
    ): Double? {
        val w = trades.map { swing(it, moves) ?: return null }
        val all = w.sumOf { abs(it) }
        var joint = 0.0
        for (i in trades.indices) for (j in trades.indices) joint += w[i] * w[j] * link(trades[i], trades[j], moves)
        if (all <= 0.0) return null
        return if (joint <= all * all / trades.size) trades.size.toDouble() else all * all / joint
    }

    /** What each trade gains or loses from here when Bitcoin moves by [percent]. Null where its share is unknown. */
    fun shock(
        trades: List<PlanPlay>,
        moves: Moves,
        percent: Double,
        gap: Boolean,
    ): List<Double?> = trades.map { t -> moves.bitcoin[t.position.symbol]?.let { change(t, t.now * (1 + it * percent / 100), gap) } }

    private fun change(
        t: PlanPlay,
        price: Double,
        gap: Boolean,
    ): Double {
        val at = price.coerceAtLeast(t.now * 0.01)
        return t.result(t.to(at, gap), at) - t.result(t.start, t.now)
    }

    /** The next 24 hours, with the coins linked as they were last week, or [apart] as if nothing linked them. */
    fun nextDay(
        trades: List<PlanPlay>,
        moves: Moves,
        gap: Boolean = false,
        apart: Boolean = false,
        runs: Int = 4_000,
    ): NextDay? {
        val days = trades.map { moves.day[it.position.symbol] ?: return null }
        if (trades.isEmpty()) return null
        val mix = root(trades, moves, apart)
        val random = Random(SEED)
        var all = 0
        val results =
            List(runs) {
                val pull = DoubleArray(trades.size) { random.nextGaussian() }
                var stopped = 0
                val sum =
                    trades.indices.sumOf { i ->
                        val move = (0..i).sumOf { k -> mix[i][k] * pull[k] }
                        val t = trades[i]
                        val price = t.now * (1 + move * days[i])
                        if (t.to(price.coerceAtLeast(t.now * 0.01)).end == PlayEnd.STOP) stopped++
                        change(t, price, gap)
                    }
                if (stopped == trades.size) all++
                sum
            }
        return NextDay(results.sorted(), all.toDouble() / runs)
    }

    /** An unknown link counts as the whole of it, as in [SameBet]. */
    private fun link(
        a: PlanPlay,
        b: PlanPlay,
        moves: Moves,
    ): Double = moves.link(a.position.symbol, b.position.symbol) ?: 1.0

    /** The lower triangle whose square is the table of links. */
    private fun root(
        trades: List<PlanPlay>,
        moves: Moves,
        apart: Boolean,
    ): Array<DoubleArray> {
        val n = trades.size
        val out = Array(n) { DoubleArray(n) }
        for (i in 0 until n) {
            for (j in 0..i) {
                var left =
                    if (i == j) {
                        1.0
                    } else if (apart) {
                        0.0
                    } else {
                        link(trades[i], trades[j], moves)
                    }
                for (k in 0 until j) left -= out[i][k] * out[j][k]
                out[i][j] = if (i == j) sqrt(left.coerceAtLeast(1e-9)) else left / out[j][j]
            }
            // Links measured in pairs need not fit together; the row is brought back to a usual day.
            val size = sqrt(out[i].sumOf { it * it })
            for (j in 0..i) out[i][j] /= size
        }
        return out
    }

    private const val SEED = 2_024L
}

internal val PlanPlay.sign: Int get() = if (position.side == Side.LONG) 1 else -1
