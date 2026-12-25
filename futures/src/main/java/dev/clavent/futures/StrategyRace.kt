package dev.clavent.futures

import kotlinx.serialization.Serializable
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Where a variant comes from and whom it races (ADR-0094). Strategies without a lineage are first of their family. */
@Serializable
data class StrategyLineage(
    /** The strategy this one was derived from; never changes. */
    val parentId: String,
    /** The id of the family's first strategy. */
    val family: String,
    /** The how-manieth try of the family this race is. Later tries face a stricter bar. */
    val trial: Int,
    /** The incumbent it races now; null once it holds the family's seat itself. */
    val rival: String?,
    /** Only trades entered from this moment on count in the race. */
    val from: Long,
)

/** What a variant changed. */
enum class StrategyChange { ENTRY, EXIT, REGIME }

fun StrategyPlan.changesFrom(parent: StrategyPlan): Set<StrategyChange> =
    buildSet {
        if (long != parent.long || short != parent.short) add(StrategyChange.ENTRY)
        if (stopAtr != parent.stopAtr || targetR != parent.targetR || maxBars != parent.maxBars || adaptiveExits != parent.adaptiveExits) {
            add(StrategyChange.EXIT)
        }
        if (regimes != parent.regimes) add(StrategyChange.REGIME)
    }

enum class RaceVerdict { RUNNING, WON, LOST }

/**
 * A variant against its incumbent on the same live candles (ADR-0094). Pure: the same candles give the same race, whether
 * the phone was awake or asleep.
 *
 * Time since [from] is cut into blocks at least as long as either side may hold a trade. A block is compared only when
 * every trade entered in it must have ended on both sides; a coin whose result is missing on one side is left out of that
 * block on both. All coins of a block are one observation, because they move together. A block in which both sides earned
 * the same says nothing about which is better and is no evidence.
 */
class StrategyRace private constructor(
    val trial: Int,
    val blockDays: Int,
    private val blocks: List<Block>,
) {
    private class Block(val own: List<StrategyTrade>, val other: List<StrategyTrade>) {
        val gain = own.sumOf { it.r } - other.sumOf { it.r }
        val differs get() = abs(gain) > SAME_R
    }

    private val gains = blocks.filter { it.differs }.map { it.gain }

    /** Both sides over exactly the same blocks and coins. */
    val own: StrategyScore = StrategyScore.of(blocks.flatMap { it.own })
    val other: StrategyScore = StrategyScore.of(blocks.flatMap { it.other })

    /** Independent observations so far. */
    val evidence: Int get() = gains.size

    /** The evidence at which the next decision can fall; null after the last one. */
    val nextLook: Int? = LOOKS.firstOrNull { it > gains.size }

    /** The decision point the race passed last; zero before the first. */
    val lastLook: Int = LOOKS.lastOrNull { it <= gains.size } ?: 0

    /** How much more the variant earned per block that differed. */
    val gain: Double = if (gains.isEmpty()) 0.0 else gains.average()
    val error: Double? = if (gains.size < 2) null else errorOf(gains)

    /** The [gain] a decision taken on today's evidence would ask for. */
    val needed: Double? = error?.takeIf { gains.size >= MIN_SHOWN }?.let { it * critical(gains.size, trial) }

    val verdict: RaceVerdict = decide()

    /**
     * Decisions fall only at fixed amounts of evidence, each on the first blocks up to it. Looking after every candle until
     * the variant happens to be ahead would prefer luck. Nothing after a decision point changes the decision taken there,
     * so a phone that slept through it decides as one that was awake.
     */
    private fun decide(): RaceVerdict {
        for ((i, look) in LOOKS.withIndex()) {
            if (gains.size < look) return RaceVerdict.RUNNING
            val seen = gains.take(look)
            if (wins(seen)) return RaceVerdict.WON
            if (i == LOOKS.lastIndex || (i > 0 && seen.average() <= 0)) return RaceVerdict.LOST
        }
        return RaceVerdict.RUNNING
    }

    private fun wins(seen: List<Double>): Boolean {
        val mean = seen.average()
        val withoutBest = (seen.sum() - seen.max()) / (seen.size - 1)
        if (mean <= 0 || withoutBest <= 0 || mean < critical(seen.size, trial) * errorOf(seen)) return false
        var left = seen.size
        val mine = blocks.takeWhile { block -> (left > 0).also { if (block.differs) left-- } }.flatMap { it.own }
        return mine.size >= StrategyJudge.MIN_LIVE && mine.sumOf { it.r } > 0
    }

    companion object {
        /** Differing blocks at which a race may be decided. */
        val LOOKS = listOf(15, 25, 40, 60, 90)

        /** The chance that any of a family's variants, however many are tried, replaces an incumbent it does not beat. */
        const val FAMILY_ALPHA = 0.05
        const val MAX_DAYS = 240
        private const val SAME_R = 1e-9
        private const val MIN_SHOWN = 5
        private const val DAY = 24 * 60 * 60_000L

        /** A coin this far behind the others has stopped trading; the race goes on without it. */
        private const val STALLED = 7 * DAY

        /**
         * The error chance one decision of the [trial]-th variant may spend. The shares of all trials sum to
         * [FAMILY_ALPHA] without knowing how many will follow, so a later variant never changes an earlier race.
         */
        fun alpha(trial: Int): Double = FAMILY_ALPHA / (trial.toDouble() * (trial + 1)) / LOOKS.size

        /** How many errors above zero the mean of [count] blocks must be. */
        fun critical(
            count: Int,
            trial: Int,
        ): Double {
            val alpha = alpha(trial)
            var low = 0.0
            var high = 1_000.0
            repeat(60) {
                val middle = (low + high) / 2
                if (tail(middle, count - 1) > alpha) low = middle else high = middle
            }
            return high
        }

        /** P(T > t) of Student's t for t >= 0, by the finite series for whole degrees of freedom. */
        internal fun tail(
            t: Double,
            freedom: Int,
        ): Double {
            val angle = atan(t / sqrt(freedom.toDouble()))
            val square = cos(angle) * cos(angle)
            val odd = freedom % 2 == 1
            var term = if (odd) cos(angle) else 1.0
            var sum = 0.0
            var k = if (odd) 3 else 2
            while (k <= freedom) {
                sum += term
                term *= square * (k - 1) / k
                k += 2
            }
            val inside = if (odd) 2 / Math.PI * (angle + sin(angle) * sum) else sin(angle) * sum
            return ((1 - inside) / 2).coerceAtLeast(0.0)
        }

        private fun errorOf(values: List<Double>): Double {
            val mean = values.average()
            return sqrt(values.sumOf { (it - mean) * (it - mean) } / (values.size - 1) / values.size)
        }

        private fun hold(plan: StrategyPlan) = plan.maxBars * plan.timeframe.millis

        private fun blockDays(
            a: StrategyPlan,
            b: StrategyPlan,
        ): Int = ((maxOf(hold(a), hold(b)) + DAY - 1) / DAY).toInt()

        /** The fewest days after which a race between these two could be decided. */
        fun fewestDays(
            a: StrategyPlan,
            b: StrategyPlan,
        ): Int = blockDays(a, b) * (LOOKS.first() + 1)

        fun of(
            variant: Strategy,
            incumbent: Strategy,
            trades: List<StrategyTrade>,
            incumbentTrades: List<StrategyTrade>,
        ): StrategyRace {
            val lineage = requireNotNull(variant.lineage)
            val from = lineage.from
            val days = blockDays(variant.plan, incumbent.plan)
            val length = days * DAY
            val hold = maxOf(hold(variant.plan), hold(incumbent.plan))
            val symbols = variant.symbols.filter { it in incumbent.symbols }

            // Up to where both sides have judged each coin.
            val seen =
                symbols.associateWith { symbol ->
                    val step = variant.plan.timeframe.millis
                    minOf(variant.judged[symbol] ?: from, incumbent.judged[symbol] ?: from).coerceAtLeast(from - step) + step
                }
            val newest = seen.values.maxOrNull() ?: return StrategyRace(lineage.trial, days, emptyList())
            val until = seen.values.filter { it > newest - STALLED }.min()
            // A side that still held an older trade could not enter, so the coin joins once both were free.
            val free =
                (trades + incumbentTrades).filter { it.entryAt < from }.groupBy { it.symbol }
                    .mapValues { (_, old) -> old.maxOf { it.exitAt ?: Long.MAX_VALUE } }

            fun cells(rows: List<StrategyTrade>) = rows.filter { it.entryAt >= from }.groupBy { it.symbol to (it.entryAt - from) / length }
            val mine = cells(trades)
            val theirs = cells(incumbentTrades)
            val count = ((until - hold - from) / length).coerceAtLeast(0)
            val blocks =
                (0 until count).mapNotNull { b ->
                    val start = from + b * length
                    val usable =
                        symbols.filter { symbol ->
                            (free[symbol] ?: from) <= start && seen.getValue(symbol) >= start + length + hold &&
                                (mine[symbol to b].orEmpty() + theirs[symbol to b].orEmpty()).all { it.counts }
                        }
                    Block(usable.flatMap { mine[it to b].orEmpty() }, usable.flatMap { theirs[it to b].orEmpty() })
                        .takeIf { it.own.isNotEmpty() || it.other.isNotEmpty() }
                }
            return StrategyRace(lineage.trial, days, blocks)
        }

        /**
         * The next step of a racing [variant], or null. It is ended like any other trial when it loses by itself. It never
         * becomes proven while it races, and it takes a proven incumbent's place only when it carries a proof of its own.
         */
        fun next(
            variant: Strategy,
            incumbent: Strategy,
            trades: List<StrategyTrade>,
            incumbentTrades: List<StrategyTrade>,
            exams: Int,
            now: Long,
        ): StrategyStep? {
            val alone = StrategyJudge.next(variant, trades, exams, now)
            if (alone?.kind == StrategyStepKind.RETIRED_DRAWDOWN || alone?.kind == StrategyStepKind.RETIRED_LOSS) return alone
            val live = StrategyScore.of(trades)

            fun step(kind: StrategyStepKind) = StrategyStep(now, kind, live.trades, live.avgR)
            val ready = incumbent.status != StrategyStatus.PROVEN || StrategyJudge.proves(variant, trades, exams)
            val verdict = of(variant, incumbent, trades, incumbentTrades).verdict
            return when {
                verdict == RaceVerdict.LOST -> step(StrategyStepKind.OUTRACED)
                verdict == RaceVerdict.WON && ready -> step(StrategyStepKind.TOOK_OVER)
                now - requireNotNull(variant.lineage).from > MAX_DAYS * DAY -> step(StrategyStepKind.OUTRACED)
                else -> null
            }
        }
    }
}
