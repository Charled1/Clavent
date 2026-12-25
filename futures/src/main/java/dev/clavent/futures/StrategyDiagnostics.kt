package dev.clavent.futures

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

@Serializable
data class StressSample(
    val runs: Int,
    val days: Int,
    val losingShare: Double,
    val drawdown95R: Double,
    val losingStreak95Days: Int,
)

@Serializable
data class ForwardFold(
    val from: Long,
    val until: Long,
    val adaptive: Boolean,
    val trades: Int,
    val totalR: Double,
)

@Serializable
data class CoinLink(val first: String, val second: String, val bars: Int, val correlation: Double)

@Serializable
data class StrategyDiagnostics(
    val stress: StressSample?,
    val folds: List<ForwardFold>,
    val links: List<CoinLink>,
    val points: Int?,
    val execution: List<ExecutionScenario> = emptyList(),
) {
    companion object {
        /** Resample three consecutive active exit days together, preserving simultaneous outcomes across coins. */
        internal fun stress(rows: List<StrategyTrade>): StressSample? {
            val days =
                rows.filter { it.counts }.groupBy { TradingDay.dayOf(it.exitAt!!) }
                    .toSortedMap().values.map { day -> day.sumOf { it.r } }
            if (days.size < 10) return null
            val runs = 500
            val random = Random(20261220)
            val drops = DoubleArray(runs)
            val streaks = IntArray(runs)
            var losses = 0
            repeat(runs) { run ->
                var net = 0.0
                var high = 0.0
                var streak = 0
                var start = 0
                repeat(days.size) { i ->
                    if (i % 3 == 0) start = random.nextInt(days.size)
                    val change = days[(start + i % 3) % days.size]
                    net += change
                    high = maxOf(net, high)
                    drops[run] = maxOf(drops[run], high - net)
                    streak = if (change < 0) streak + 1 else 0
                    streaks[run] = maxOf(streaks[run], streak)
                }
                if (net < 0) losses++
            }
            val p95 = runs * 95 / 100 - 1
            return StressSample(runs, days.size, losses.toDouble() / runs, drops.sorted()[p95], streaks.sorted()[p95])
        }

        /** Expanding training window. A crossing trade cannot influence either neighbouring test. */
        internal fun forward(
            fixed: List<StrategyTrade>,
            adaptive: List<StrategyTrade>,
            from: Long,
            until: Long,
        ): List<ForwardFold> {
            fun boundary(i: Int) = from + (until - from) * i / 5
            return (2..4).mapNotNull { i ->
                val start = boundary(i)
                val end = boundary(i + 1)

                fun train(rows: List<StrategyTrade>) = rows.filter { it.counts && it.entryAt >= from && it.exitAt!! <= start }
                val a = train(fixed)
                val b = train(adaptive)
                if (minOf(a.size, b.size) < 10) return@mapNotNull null
                val useAdaptive = b.sumOf { it.r } / b.size > a.sumOf { it.r } / a.size
                val test =
                    (if (useAdaptive) adaptive else fixed)
                        .filter { it.counts && it.entryAt >= start && it.exitAt!! <= end }
                ForwardFold(start, end, useAdaptive, test.size, test.sumOf { it.r })
            }
        }

        /** Pearson correlation of same-interval returns. Missing candles never bridge a gap. */
        internal fun links(
            markets: List<Bars>,
            from: Long,
            until: Long,
        ): List<CoinLink> {
            val returns =
                markets.associate { bars ->
                    val step = bars.timeframe.millis
                    bars.symbol to
                        buildMap<Long, Double> {
                            for (i in 1 until bars.size) {
                                if (bars.time[i] < from || bars.time[i] + step > until || bars.time[i] - bars.time[i - 1] != step) continue
                                val change = bars.close[i] / bars.close[i - 1] - 1
                                if (change.isFinite()) put(bars.time[i], change)
                            }
                        }
                }
            val pairs = mutableListOf<CoinLink>()
            for ((first, x) in returns) for ((second, y) in returns) {
                if (first >= second) continue
                val times = x.keys.intersect(y.keys)
                if (times.size < 30) continue
                val mx = times.sumOf { x.getValue(it) } / times.size
                val my = times.sumOf { y.getValue(it) } / times.size
                var xx = 0.0
                var yy = 0.0
                var xy = 0.0
                for (time in times) {
                    val dx = x.getValue(time) - mx
                    val dy = y.getValue(time) - my
                    xx += dx * dx
                    yy += dy * dy
                    xy += dx * dy
                }
                if (xx > 1e-24 && yy > 1e-24) {
                    pairs += CoinLink(first, second, times.size, (xy / sqrt(xx * yy)).coerceIn(-1.0, 1.0))
                }
            }
            return pairs.sortedByDescending { abs(it.correlation) }
        }

        /** Descriptive practice rating only. Never changes the promotion or order gates. */
        internal fun rate(
            score: StrategyScore,
            periods: List<StrategyScore>,
            stress: StressSample?,
        ): Int? {
            if (score.trades < StrategyLab.MIN_PRACTICE || score.error == null || stress == null) return null
            val edge = score.avgR.coerceIn(0.0, 1.0)
            val recovery = score.totalR.coerceAtLeast(0.0) / (abs(score.totalR) + stress.drawdown95R + 1e-9)
            val stable = periods.count { it.avgR > 0 }.toDouble() / periods.size
            val robust = if ((score.withoutBestDayR ?: 0.0) > 0) 1 - stress.losingShare else 0.0
            return (25 * (edge + recovery + stable + robust)).roundToInt()
        }
    }
}
