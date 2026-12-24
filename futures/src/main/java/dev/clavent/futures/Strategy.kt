package dev.clavent.futures

import kotlinx.serialization.Serializable
import kotlin.math.log2
import kotlin.math.sqrt

/** What a strategy trades and how it gets out. [long] and [short] are rules in the [StrategyLanguage]; at least one is set. */
@Serializable
data class StrategyPlan(
    val timeframe: Timeframe,
    val long: String? = null,
    val short: String? = null,
    /** Distance of the stop from the entry, in ATR(14) of the strategy's own candles. */
    val stopAtr: Double,
    /** Distance of the target, in multiples of the stop distance. */
    val targetR: Double,
    /** The trade is closed at the close of this many candles when neither was reached. */
    val maxBars: Int,
    val waitMinutes: Int = LimitEntry.LEGACY_MINUTES,
    val adaptiveExits: Boolean = false,
    /** Enter only when the signal candle is in one of these; empty means in any (ADR-0094). */
    val regimes: List<MarketRegime> = emptyList(),
)

/** A [StrategyPlan] whose rules were parsed and whose numbers are in range. */
class StrategyCode private constructor(
    val plan: StrategyPlan,
    val long: StrategyRule?,
    val short: StrategyRule?,
) {
    val readsBitcoin: Boolean = long?.readsBitcoin == true || short?.readsBitcoin == true

    /** Candles read before the first signal may count. Averages need a few periods to forget where they started. */
    val warmUp: Int = maxOf(MIN_WARM_UP, 3 * maxOf(long?.warmUp ?: 0, short?.warmUp ?: 0))

    /** Two plans that trade the same, however the rule was typed. */
    fun sameAs(other: StrategyCode): Boolean =
        long == other.long && short == other.short && plan.timeframe == other.plan.timeframe &&
            plan.stopAtr == other.plan.stopAtr && plan.targetR == other.plan.targetR && plan.maxBars == other.plan.maxBars &&
            plan.adaptiveExits == other.plan.adaptiveExits && plan.regimes == other.plan.regimes

    companion object {
        private const val MIN_WARM_UP = 60
        val STOP_ATR = 0.5..6.0
        val TARGET_R = 0.5..10.0
        val MAX_BARS = 1..200

        fun of(plan: StrategyPlan): StrategyCode {
            val long = plan.long?.takeIf { it.isNotBlank() }?.let { named("long", it) }
            val short = plan.short?.takeIf { it.isNotBlank() }?.let { named("short", it) }
            if (long == null && short == null) throw StrategyRuleException("give a long rule, a short rule or both")
            if (plan.stopAtr !in STOP_ATR) throw StrategyRuleException("stop_atr must be ${STOP_ATR.start} to ${STOP_ATR.endInclusive}")
            if (plan.targetR !in TARGET_R) throw StrategyRuleException("target_r must be ${TARGET_R.start} to ${TARGET_R.endInclusive}")
            if (plan.waitMinutes < LimitEntry.MIN_WAIT_MINUTES) throw StrategyRuleException("wait_minutes must be at least 11")
            if (plan.maxBars !in MAX_BARS) throw StrategyRuleException("max_bars must be ${MAX_BARS.first} to ${MAX_BARS.last}")
            if (MarketRegime.UNKNOWN in plan.regimes) throw StrategyRuleException("regimes may be RANGE, UP, DOWN and SHOCK")
            return StrategyCode(plan.copy(long = long?.text, short = short?.text, regimes = plan.regimes.distinct().sorted()), long, short)
        }

        private fun named(
            side: String,
            text: String,
        ): StrategyRule =
            try {
                StrategyLanguage.parse(text)
            } catch (e: StrategyRuleException) {
                throw StrategyRuleException("$side: ${e.message}")
            }
    }
}

/**
 * Where a strategy stands. It never skips a step: a passed exam puts it on TRIAL with virtual trades on live prices, and
 * only those trades can make it PROVEN. Both can end as RETIRED; a failed exam is REFUSED.
 */
enum class StrategyStatus { TRIAL, PROVEN, RETIRED, REFUSED }

enum class StrategyStepKind {
    PASSED,
    PROVEN,

    /** Newer trades no longer carry the proof; the strategy is back on trial. */
    WEAKENED,

    /** The exam had too few trades to judge. */
    FAILED_FEW,
    FAILED_LOSS,

    /** The exam gained, but entering at any other moment with the same exits gained as much. */
    FAILED_NO_EDGE,
    RETIRED_LOSS,
    RETIRED_DRAWDOWN,
    RETIRED_UNDECIDED,
    RETIRED_BY_AGENT,
    RETIRED_BY_USER,

    /** A variant beat the incumbent it raced and took its place (ADR-0094). */
    TOOK_OVER,

    /** The incumbent a variant raced ended by itself; the oldest variant carries the family on. */
    INHERITED,

    /** A variant did not beat its incumbent. */
    OUTRACED,

    /** A variant of it did better on the same live candles. */
    REPLACED,
}

/** One line of a strategy's life, with the numbers the decision was made on. */
@Serializable
data class StrategyStep(
    val at: Long,
    val kind: StrategyStepKind,
    val trades: Int = 0,
    val avgR: Double = 0.0,
    val note: String? = null,
)

/** Results in R: 1R is what one trade risks between its entry and its stop, so coins and leverage compare. */
@Serializable
data class StrategyScore(
    val trades: Int,
    val avgR: Double,
    val winRate: Double,
    /** Standard error of [avgR], counting trades opened on one day as moving together. Null when the days are too few. */
    val error: Double?,
    val maxDrawdownR: Double,
    val entryDays: Int = 0,
    val withoutBestDayR: Double? = null,
) {
    val totalR: Double get() = avgR * trades

    /** How many errors the average is away from zero. */
    val z: Double get() = if (error == null || error <= 0.0) 0.0 else avgR / error

    operator fun plus(other: StrategyScore): StrategyScore {
        val n = trades + other.trades
        if (trades == 0) return other
        if (other.trades == 0) return this
        val both =
            if (error == null || other.error == null) {
                null
            } else {
                sqrt(square(error * trades) + square(other.error * other.trades)) / n
            }
        return StrategyScore(
            trades = n,
            avgR = (totalR + other.totalR) / n,
            winRate = (winRate * trades + other.winRate * other.trades) / n,
            error = both,
            maxDrawdownR = maxOf(maxDrawdownR, other.maxDrawdownR),
        )
    }

    companion object {
        val NONE = StrategyScore(0, 0.0, 0.0, null, 0.0)
        private const val MIN_DAYS = 5

        private fun square(v: Double) = v * v

        /** Scores the closed ones of [trades]. */
        fun of(trades: List<StrategyTrade>): StrategyScore {
            val closed = trades.filter { it.counts }
            if (closed.isEmpty()) return NONE
            val mean = closed.sumOf { it.r } / closed.size
            val days = closed.groupBy { TradingDay.dayOf(it.entryAt) }.values
            val best = days.maxBy { day -> day.sumOf { it.r } }
            val remaining = closed.size - best.size
            val error =
                if (days.size < MIN_DAYS) {
                    null
                } else {
                    val spread = days.sumOf { day -> square(day.sumOf { it.r - mean }) }
                    sqrt(spread * days.size / (days.size - 1)) / closed.size
                }
            return StrategyScore(
                trades = closed.size,
                avgR = mean,
                winRate = closed.count { it.r > 0 }.toDouble() / closed.size,
                error = error,
                maxDrawdownR = drawdown(closed),
                entryDays = days.size,
                withoutBestDayR = if (remaining == 0) null else days.filterNot { it === best }.sumOf { day -> day.sumOf { it.r } } / remaining,
            )
        }

        /** Exits on the same candle have no known order. Book their net result together. */
        private fun realized(trades: List<StrategyTrade>) =
            trades.filter { it.counts }.groupBy { it.exitAt!! }.toSortedMap().values.map { rows -> rows.sumOf { it.r } }

        private fun drawdown(closed: List<StrategyTrade>): Double {
            var total = 0.0
            var peak = 0.0
            var deepest = 0.0
            for (net in realized(closed)) {
                total += net
                peak = maxOf(peak, total)
                deepest = maxOf(deepest, peak - total)
            }
            return deepest
        }

        /** The running total after each distinct exit time, thinned to [points] for a chart. Starts at zero. */
        fun curve(
            trades: List<StrategyTrade>,
            points: Int = CURVE_POINTS,
        ): List<Double> {
            val totals = mutableListOf(0.0)
            realized(trades).forEach { totals += totals.last() + it }
            if (totals.size <= points) return totals
            return List(points) { totals[it * (totals.size - 1) / (points - 1)] }
        }

        private const val CURVE_POINTS = 40
    }
}

/** The one exam a strategy took: how it did on the history it was built on, then on the sealed end of it. */
@Serializable
data class StrategyExam(
    val from: Long,
    val sealedFrom: Long,
    val to: Long,
    val practice: StrategyScore,
    val sealed: StrategyScore,
    /** The average of entering at any moment of the sealed part with the same exits and the same mix of sides. */
    val anyEntryR: Double,
    val practiceCurve: List<Double>,
    val sealedCurve: List<Double>,
    val diagnostics: StrategyDiagnostics? = null,
)

enum class StrategyExit {
    TARGET,
    STOP,
    TIME,

    /**
     * The end is unknown and the trade is not counted: the phone was away longer than the history reaches, or the strategy
     * ended before the trade did.
     */
    UNKNOWN,
}

/** One virtual trade of a strategy, worked out from candles alone. While it is open, [r] is where it stands now. */
@Serializable
data class StrategyTrade(
    val strategyId: String,
    val symbol: String,
    val side: Side,
    val entryAt: Long,
    val entry: Double,
    val stop: Double,
    val target: Double,
    val r: Double,
    val exitAt: Long? = null,
    val exit: Double? = null,
    val reason: StrategyExit? = null,
    val regime: MarketRegime = MarketRegime.UNKNOWN,
) {
    /** The same candle of the same coin can open one trade only, so a repeated run never counts it twice. */
    val id: String get() = "$strategyId:$symbol:$entryAt"
    val open: Boolean get() = exitAt == null

    /** Closed with a known result. */
    val counts: Boolean get() = exitAt != null && reason != StrategyExit.UNKNOWN
}

@Serializable
data class Strategy(
    val id: String,
    val name: String,
    /** What it does in one plain sentence, in the user's language. */
    val how: String,
    /** Why the agent expects it to work. */
    val idea: String,
    val plan: StrategyPlan,
    val symbols: List<String>,
    val status: StrategyStatus,
    val createdAt: Long,
    val exam: StrategyExam,
    val steps: List<StrategyStep>,
    /** Per coin, the last closed candle whose signal was judged. */
    val judged: Map<String, Long> = emptyMap(),
    /** Set for a variant of another strategy (ADR-0094). */
    val lineage: StrategyLineage? = null,
) {
    val active: Boolean get() = status == StrategyStatus.TRIAL || status == StrategyStatus.PROVEN

    /** A variant that still has to beat its incumbent. Of a family at most one active member does not race. */
    val racing: Boolean get() = active && lineage?.rival != null
    val family: String get() = lineage?.family ?: id

    /** When it last began to stand on its own. */
    val trialSince: Long
        get() = steps.lastOrNull { it.kind == StrategyStepKind.TOOK_OVER || it.kind == StrategyStepKind.INHERITED }?.at ?: createdAt
    val endedAt: Long? get() = steps.lastOrNull()?.at?.takeIf { !active }
}

/** When live trades prove or end a strategy. Pure, so the page can show how far a trial is. */
object StrategyJudge {
    const val MIN_LIVE = 20

    /** Only this many newest live trades are judged, and from then on the exam no longer counts: a market changes. */
    const val WINDOW = 60
    private const val TRIAL_DAYS = 120
    private const val DAY = 24 * 60 * 60_000L
    private const val EXAM_MEMORY = 30 * DAY
    private const val MIN_DROP_R = 8.0
    private const val DROP_MARGIN = 1.5

    /** A proven strategy goes back to trial only when the proof is clearly gone, so it does not flicker. */
    private const val KEEP_MARGIN = 0.5

    /** The errors above zero that change the status: the full bar for a trial, less to lose a proof than to win it. */
    private fun turn(
        status: StrategyStatus,
        exams: Int,
    ): Double = if (status == StrategyStatus.PROVEN) bar(exams) - KEEP_MARGIN else bar(exams)

    /** The average at which the status of [strategy] changes; null while the days are too few to tell. */
    fun needed(
        strategy: Strategy,
        evidence: StrategyScore,
        exams: Int,
    ): Double? = evidence.error?.let { it * turn(strategy.status, exams) }

    /**
     * How many errors above zero the average must be. The heuristic threshold rises with the
     * number of exams taken lately: the best of many tries looks good by itself.
     */
    fun bar(exams: Int): Double = 1.96 + 0.25 * log2(exams.coerceAtLeast(1).toDouble())

    /** Exams that raise the bar for [strategy]: all taken in the month up to its own, or every try of its family if more. */
    fun examsAround(
        strategy: Strategy,
        all: List<Strategy>,
    ): Int =
        maxOf(
            all.count { it.createdAt in strategy.createdAt - EXAM_MEMORY..strategy.createdAt },
            (strategy.lineage?.trial ?: 0) + 1,
        )

    /**
     * The result a decision on [strategy] is made on. A variant was written by someone who had watched its parent trade, so
     * history tells nothing new about it: only its own live trades count.
     */
    fun evidence(
        strategy: Strategy,
        live: List<StrategyTrade>,
    ): StrategyScore = if (strategy.lineage == null) evidence(strategy.exam, live) else StrategyScore.of(recent(live))

    private fun recent(live: List<StrategyTrade>) = live.filter { it.counts }.sortedBy { it.exitAt }.takeLast(WINDOW)

    /** The result a decision is made on. */
    fun evidence(
        exam: StrategyExam,
        live: List<StrategyTrade>,
    ): StrategyScore {
        val recent = recent(live)
        val score = StrategyScore.of(recent)
        return if (recent.size < WINDOW) exam.sealed + score else score
    }

    /** The deepest fall from its best a strategy may take: clearly more than it ever showed in its tests. */
    fun dropLimit(exam: StrategyExam): Double =
        maxOf(MIN_DROP_R, DROP_MARGIN * maxOf(exam.practice.maxDrawdownR, exam.sealed.maxDrawdownR))

    /** Whether the live trades of [strategy] earn the full proof. */
    fun proves(
        strategy: Strategy,
        trades: List<StrategyTrade>,
        exams: Int,
    ): Boolean {
        val recent = StrategyScore.of(recent(trades))
        return recent.trades >= MIN_LIVE && recent.error != null && (recent.withoutBestDayR ?: 0.0) > 0 &&
            evidence(strategy, trades).z >= bar(exams)
    }

    /** The next step for an active strategy, or null when nothing changes. */
    fun next(
        strategy: Strategy,
        trades: List<StrategyTrade>,
        exams: Int,
        now: Long,
    ): StrategyStep? {
        if (!strategy.active) return null
        val live = trades.filter { it.counts }
        val all = StrategyScore.of(live)
        val recent = StrategyScore.of(recent(live))

        fun step(kind: StrategyStepKind) = StrategyStep(now, kind, all.trades, all.avgR)
        if (all.maxDrawdownR >= dropLimit(strategy.exam)) return step(StrategyStepKind.RETIRED_DRAWDOWN)
        if (recent.trades >= MIN_LIVE && recent.avgR <= 0) return step(StrategyStepKind.RETIRED_LOSS)
        return when (strategy.status) {
            StrategyStatus.TRIAL ->
                when {
                    proves(strategy, live, exams) -> step(StrategyStepKind.PROVEN)
                    now - strategy.trialSince > TRIAL_DAYS * DAY -> step(StrategyStepKind.RETIRED_UNDECIDED)
                    else -> null
                }
            else -> if (evidence(strategy, live).z < turn(strategy.status, exams)) step(StrategyStepKind.WEAKENED) else null
        }
    }

    fun statusAfter(kind: StrategyStepKind): StrategyStatus =
        when (kind) {
            StrategyStepKind.PASSED, StrategyStepKind.WEAKENED, StrategyStepKind.TOOK_OVER, StrategyStepKind.INHERITED -> StrategyStatus.TRIAL
            StrategyStepKind.PROVEN -> StrategyStatus.PROVEN
            StrategyStepKind.FAILED_FEW, StrategyStepKind.FAILED_LOSS, StrategyStepKind.FAILED_NO_EDGE -> StrategyStatus.REFUSED
            else -> StrategyStatus.RETIRED
        }
}
