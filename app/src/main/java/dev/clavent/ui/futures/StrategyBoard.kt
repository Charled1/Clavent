package dev.clavent.ui.futures

import dev.clavent.futures.FuturesStore
import dev.clavent.futures.Strategy
import dev.clavent.futures.StrategyJudge
import dev.clavent.futures.StrategyRace
import dev.clavent.futures.StrategyScore
import dev.clavent.futures.StrategyStatus
import dev.clavent.futures.StrategyStep
import dev.clavent.futures.StrategyStepKind
import dev.clavent.futures.StrategyTrade
import dev.clavent.futures.TradingDay

/** One strategy with its live trades counted, as the list and the detail page show it. */
internal data class StrategyLine(
    val strategy: Strategy,
    /** Newest first. */
    val trades: List<StrategyTrade>,
    val live: StrategyScore,
    val liveCurve: List<Double>,
    /** What a decision is made on: the exam and the newest live trades together. */
    val evidence: StrategyScore,
    /** The average at which its status changes: a proof won or lost. Null while the days are too few to tell. */
    val needed: Double?,
    /** The strategy a variant was derived from, also when it is retired by now. */
    val parent: Strategy? = null,
    /** Set while a variant races its incumbent (ADR-0094). */
    val race: RaceLine? = null,
) {
    val open: List<StrategyTrade> get() = trades.filter { it.open }

    /** Closed live trades still missing before the strategy can be judged. */
    val left: Int get() = (StrategyJudge.MIN_LIVE - live.trades).coerceAtLeast(0)
}

/** A variant's race against [rival], over the live window both share. */
internal data class RaceLine(
    val rival: Strategy,
    val race: StrategyRace,
)

/** One line of the agent's notebook. */
internal data class DiaryEntry(
    val strategy: Strategy,
    val step: StrategyStep,
)

internal data class StrategyBoard(
    /** Running strategies, the proven ones first, then the others, newest first. */
    val active: List<StrategyLine>,
    val ended: List<StrategyLine>,
    /** Every live trade that closed in the last 30 days, also of strategies that were retired since. */
    val month: StrategyScore,
    /** The running total at the end of each day, from zero. */
    val monthCurve: List<Double>,
    val monthFrom: Long,
    val diary: List<DiaryEntry>,
) {
    val exams: Int get() = active.size + ended.size
    val passed: Int get() = active.size + ended.count { it.strategy.status != StrategyStatus.REFUSED }
    val proven: Int get() = active.count { it.strategy.status == StrategyStatus.PROVEN }
    val empty: Boolean get() = exams == 0

    fun line(id: String?): StrategyLine? = (active + ended).firstOrNull { it.strategy.id == id }

    companion object {
        private const val DAYS = 30
        private const val DAY = 24 * 60 * 60_000L

        fun of(
            store: FuturesStore,
            now: Long,
        ): StrategyBoard = of(store.strategies(), store.strategyTrades(), now)

        fun of(
            strategies: List<Strategy>,
            trades: List<StrategyTrade>,
            now: Long,
        ): StrategyBoard {
            val byStrategy = trades.sortedByDescending { it.entryAt }.groupBy { it.strategyId }
            val lines = strategies.sortedByDescending { it.createdAt }.map { line(it, byStrategy, strategies) }
            val (active, ended) = lines.partition { it.strategy.active }
            val from = now - DAYS * DAY
            val recent = trades.filter { it.counts && (it.exitAt ?: 0) > from }
            val first = TradingDay.dayOf(from)
            return StrategyBoard(
                active = families(active),
                ended = ended.sortedByDescending { it.strategy.endedAt },
                month = StrategyScore.of(recent),
                monthCurve =
                    listOf(0.0) +
                        (0..DAYS.toLong()).map { day ->
                            recent.filter { !TradingDay.dayOf(it.exitAt!!).isAfter(first.plusDays(day)) }.sumOf { it.r }
                        },
                monthFrom = from,
                diary = strategies.flatMap { s -> s.steps.map { DiaryEntry(s, it) } }.sortedByDescending { it.step.at },
            )
        }

        /** Proven ones first; a variant stands right after the strategy it races. */
        private fun families(active: List<StrategyLine>): List<StrategyLine> {
            val (racing, seated) = active.partition { it.race != null }
            return seated.sortedByDescending { it.strategy.status == StrategyStatus.PROVEN }.flatMap { line ->
                listOf(line) + racing.filter { it.race?.rival?.id == line.strategy.id }
            }
        }

        private fun line(
            strategy: Strategy,
            byStrategy: Map<String, List<StrategyTrade>>,
            all: List<Strategy>,
        ): StrategyLine {
            val trades = byStrategy[strategy.id].orEmpty()
            val evidence = StrategyJudge.evidence(strategy, trades)
            val rival = if (strategy.racing) all.firstOrNull { it.id == strategy.lineage?.rival && it.active } else null
            return StrategyLine(
                strategy = strategy,
                trades = trades,
                live = StrategyScore.of(trades),
                liveCurve = StrategyScore.curve(trades),
                evidence = evidence,
                needed = StrategyJudge.needed(strategy, evidence, StrategyJudge.examsAround(strategy, all)),
                parent = strategy.lineage?.let { origin -> all.firstOrNull { it.id == origin.parentId } },
                race = rival?.let { RaceLine(it, StrategyRace.of(strategy, it, trades, byStrategy[it.id].orEmpty())) },
            )
        }
    }
}

/**
 * The notice-worthy steps: a failed exam or a lost race is the agent's daily work, the user knows what they ended themselves,
 * and the variant that took a place says so for both.
 */
internal fun StrategyStepKind.worthANotice(): Boolean =
    when (this) {
        StrategyStepKind.FAILED_FEW, StrategyStepKind.FAILED_LOSS, StrategyStepKind.FAILED_NO_EDGE, StrategyStepKind.RETIRED_BY_USER,
        StrategyStepKind.OUTRACED, StrategyStepKind.REPLACED, StrategyStepKind.INHERITED,
        -> false
        else -> true
    }
