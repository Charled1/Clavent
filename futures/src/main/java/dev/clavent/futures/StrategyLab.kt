package dev.clavent.futures

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.Locale
import kotlin.math.abs

/** A strategy the agent wrote down and wants examined. */
data class StrategyDraft(
    val name: String,
    val how: String,
    val idea: String,
    val plan: StrategyPlan,
    val symbols: List<String>,
    /** The running strategy this is a variant of; it races that one on live prices (ADR-0094). */
    val parentId: String? = null,
)

/**
 * Where the agent's own strategies are made and judged (ADR-0080).
 *
 * The history is cut in two. On the first 70 % the agent may try rules as often as it likes ([practice]). The last 30 % is
 * sealed: a finished strategy is run on it once ([submit]), and the agent learns only whether it passed, so it cannot tune
 * a rule to the exam. What passes trades virtually on live prices and is judged there by [StrategyJudge]. A variant of a
 * running strategy takes the same exam and then has to beat that strategy in a [StrategyRace].
 */
class StrategyLab(
    private val store: FuturesStore,
    private val history: CandleHistory,
    private val fee: () -> Double,
    private val clock: () -> Long,
    private val onStep: (Strategy, StrategyStep) -> Unit = { _, _ -> },
) {
    /** How a rule did on the open part of the history. Nothing in here comes from the sealed part. */
    class Practice(
        val code: StrategyCode,
        val symbols: List<String>,
        /** Coins left out because they are unknown to the exchange or too young. */
        val missing: List<String>,
        val from: Long,
        val sealedFrom: Long,
        val score: StrategyScore,
        val anyEntryR: Double,
        /** The practice part in three equal stretches, oldest first. */
        val periods: List<StrategyScore>,
        val sides: Map<Side, StrategyScore>,
        val regimes: Map<MarketRegime, StrategyScore>,
        val coins: Map<String, StrategyScore>,
        val exits: Map<StrategyExit, Int>,
        val diagnostics: StrategyDiagnostics,
        val versus: Versus? = null,
    ) {
        /** Why an exam would be wasted on this rule, or null when it is worth one. */
        val notReady: String? =
            when {
                score.trades < MIN_PRACTICE ->
                    "only ${score.trades} practice trades; at least $MIN_PRACTICE are needed, so loosen the rule or add coins"
                score.avgR <= 0 -> "the rule loses on the practice data"
                (score.withoutBestDayR ?: 0.0) <= 0 -> "the practice profit depends on one day"
                score.avgR <= anyEntryR -> "entering at any moment with these exits does as well; the rule adds nothing"
                score.z < MIN_PRACTICE_Z -> "the practice average is within what chance explains"
                versus != null && versus.own.totalR <= versus.parent.totalR ->
                    "its parent ${versus.parentId} earned as much on the same practice period"
                else -> null
            }
    }

    /** A variant and its parent over the same coins and the same practice period. */
    class Versus(
        val parentId: String,
        val changes: Set<StrategyChange>,
        val own: StrategyScore,
        val parent: StrategyScore,
    )

    internal class Sample(
        val trades: List<StrategyTrade>,
        val always: Map<Side, List<StrategyTrade>>,
        val symbols: List<String>,
        val missing: List<String>,
        val from: Long,
        val sealedFrom: Long,
        val to: Long,
        val markets: List<Bars> = emptyList(),
        val alternate: () -> List<StrategyTrade> = { emptyList() },
    ) {
        fun practice(rows: List<StrategyTrade>) = rows.filter { it.counts && it.exitAt!! <= sealedFrom }

        fun sealed(rows: List<StrategyTrade>) = rows.filter { it.counts && it.entryAt >= sealedFrom }

        /** The average of entering any time, with symbols and sides weighted as in [of]. */
        fun anyEntry(
            of: List<StrategyTrade>,
            part: (List<StrategyTrade>) -> List<StrategyTrade>,
        ): Double {
            if (of.isEmpty()) return 0.0
            val groups = of.groupBy { it.symbol to it.side }
            val controls = always.values.flatMap(part).groupBy { it.symbol to it.side }
            return groups.entries.sumOf { (key, trades) ->
                val control = controls[key] ?: throw StrategyRuleException("no closed comparison trades for $key")
                control.map { it.r }.average() * trades.size
            } / of.size
        }
    }

    /** What the agent is trying on the workbench right now, for the page that shows it working. */
    data class Bench(
        val tries: Int,
        val code: StrategyCode,
        val score: StrategyScore,
    )

    private val _bench = MutableStateFlow<Bench?>(null)
    val bench: StateFlow<Bench?> = _bench.asStateFlow()

    fun clearBench() {
        _bench.value = null
    }

    /**
     * Tries [plan] on the open part of the history. Saves nothing and can be repeated freely. With [parentId] it is tried on
     * that strategy's coins and compared with it.
     */
    fun practice(
        plan: StrategyPlan,
        symbols: List<String>,
        parentId: String? = null,
    ): Practice {
        val code = StrategyCode.of(plan)
        val parent = parentId?.let { incumbent(it, code, store.strategies()) }
        val practice = practice(code, sample(code, parent?.symbols ?: symbols), parent)
        _bench.update { Bench((it?.tries ?: 0) + 1, code, practice.score) }
        return practice
    }

    private fun practice(
        code: StrategyCode,
        sample: Sample,
        parent: Strategy?,
    ): Practice {
        val trades = sample.practice(sample.trades)
        val stretch = (sample.sealedFrom - sample.from) / PERIODS
        val score = StrategyScore.of(trades)
        val periods =
            List(PERIODS) { p ->
                StrategyScore.of(trades.filter { ((it.entryAt - sample.from) / stretch).toInt().coerceAtMost(PERIODS - 1) == p })
            }
        val stress = StrategyDiagnostics.stress(trades)
        val other = sample.practice(sample.alternate())
        val fixed = if (code.plan.adaptiveExits) other else trades
        val adaptive = if (code.plan.adaptiveExits) trades else other
        return Practice(
            diagnostics =
                StrategyDiagnostics(
                    stress,
                    StrategyDiagnostics.forward(fixed, adaptive, sample.from, sample.sealedFrom),
                    StrategyDiagnostics.links(sample.markets, sample.from, sample.sealedFrom),
                    StrategyDiagnostics.rate(score, periods, stress),
                    ExecutionLab.scenarios(trades, sample.markets, fee()),
                ),
            code = code,
            symbols = sample.symbols,
            missing = sample.missing,
            from = sample.from,
            sealedFrom = sample.sealedFrom,
            score = score,
            anyEntryR = sample.anyEntry(trades, sample::practice),
            periods = periods,
            regimes = trades.groupBy { it.regime }.mapValues { StrategyScore.of(it.value) },
            sides = trades.groupBy { it.side }.mapValues { StrategyScore.of(it.value) },
            coins = sample.symbols.associateWith { coin -> StrategyScore.of(trades.filter { it.symbol == coin }) },
            exits = trades.groupingBy { it.reason!! }.eachCount(),
            versus = parent?.let { versus(code, sample, it) },
        )
    }

    /** Both rules warm up for their own time, so only the stretch that is open practice for both is compared. */
    private fun versus(
        code: StrategyCode,
        sample: Sample,
        parent: Strategy,
    ): Versus {
        val other = sample(StrategyCode.of(parent.plan), sample.symbols)
        val from = maxOf(sample.from, other.from)
        val until = minOf(sample.sealedFrom, other.sealedFrom)

        fun shared(rows: List<StrategyTrade>) = StrategyScore.of(rows.filter { it.counts && it.entryAt >= from && it.exitAt!! <= until })
        return Versus(parent.id, code.plan.changesFrom(parent.plan), shared(sample.trades), shared(other.trades))
    }

    /** The strategy [id] if a variant with [code] can race it. */
    private fun incumbent(
        id: String,
        code: StrategyCode,
        all: List<Strategy>,
    ): Strategy {
        val parent = all.firstOrNull { it.id == id && it.active } ?: throw StrategyRuleException("no running strategy $id to vary")
        if (parent.racing) {
            val rival = parent.lineage?.rival
            throw StrategyRuleException("$id still races $rival itself; vary $rival or wait for the result")
        }
        if (code.plan.timeframe != parent.plan.timeframe) {
            throw StrategyRuleException("a variant keeps its parent's candles (${parent.plan.timeframe}); another timeframe is a new strategy")
        }
        if (code.sameAs(StrategyCode.of(parent.plan))) throw StrategyRuleException("this is $id unchanged; change its entry, exits or regimes")
        if (StrategyRace.fewestDays(code.plan, parent.plan) > StrategyRace.MAX_DAYS) {
            throw StrategyRuleException("trades may be held so long that a race could not be decided in ${StrategyRace.MAX_DAYS} days; shorten max_bars")
        }
        return parent
    }

    /**
     * Gives [draft] its only exam and keeps the result, passed or not. Throws [StrategyRuleException] when no exam takes
     * place: a broken rule, a copy of an earlier one, weak practice, or no room.
     */
    @Synchronized
    fun submit(draft: StrategyDraft): Strategy {
        val code = StrategyCode.of(draft.plan)
        val name = draft.name.trim()
        if (name.isEmpty() || name.length > MAX_NAME) throw StrategyRuleException("name must be 1 to $MAX_NAME characters")
        if (draft.how.isBlank() || draft.how.length > MAX_HOW) throw StrategyRuleException("how must be one plain sentence, at most $MAX_HOW characters")
        if (draft.idea.length > MAX_IDEA) throw StrategyRuleException("idea must be at most $MAX_IDEA characters")
        val all = store.strategies()
        val now = clock()
        val parent = draft.parentId?.let { incumbent(it, code, all) }
        refuseForRoom(code, all, now, parent)
        val sample = sample(code, parent?.symbols ?: draft.symbols)
        val practice = practice(code, sample, parent)
        practice.notReady?.let { throw StrategyRuleException("no exam yet: $it. Improve it with futures_lab first") }
        // A variant may share most trades with its own family: the race compares what differs.
        sameTrades(code, sample, all.filter { it.family != parent?.family })?.let {
            throw StrategyRuleException(
                "this is the same bet as ${it.id} (${it.name}): most of its trades are identical. Look for a different idea, " +
                    "or enter it as a variant with parent_id",
            )
        }
        val exam = exam(sample, practice.diagnostics)
        val kind =
            when {
                exam.sealed.trades < MIN_SEALED -> StrategyStepKind.FAILED_FEW
                exam.sealed.avgR <= 0 -> StrategyStepKind.FAILED_LOSS
                (exam.sealed.withoutBestDayR ?: 0.0) <= 0 -> StrategyStepKind.FAILED_NO_EDGE
                exam.sealed.avgR <= exam.anyEntryR -> StrategyStepKind.FAILED_NO_EDGE
                else -> StrategyStepKind.PASSED
            }
        val step = StrategyStep(now, kind, exam.sealed.trades, exam.sealed.avgR)
        val strategy =
            Strategy(
                id = "S" + ((all.mapNotNull { it.id.drop(1).toIntOrNull() }.maxOrNull() ?: 0) + 1),
                name = name,
                how = draft.how.trim(),
                idea = draft.idea.trim(),
                plan = code.plan,
                symbols = sample.symbols,
                status = StrategyJudge.statusAfter(kind),
                createdAt = now,
                exam = exam,
                steps = listOf(step),
                lineage = parent?.let { StrategyLineage(it.id, it.family, lastTrial(it.family, all) + 1, it.id, now) },
            )
        store.saveStrategy(strategy)
        onStep(strategy, step)
        return strategy
    }

    private fun refuseForRoom(
        code: StrategyCode,
        all: List<Strategy>,
        now: Long,
        parent: Strategy?,
    ) {
        all.firstOrNull { code.sameAs(StrategyCode.of(it.plan)) }?.let {
            throw StrategyRuleException("${it.id} (${it.name}) is the same rule and already had its exam: ${it.status}")
        }
        if (all.count { it.active } >= MAX_ACTIVE) {
            throw StrategyRuleException("$MAX_ACTIVE strategies are already running; retire the weakest first")
        }
        if (parent != null && all.count { it.racing && it.lineage?.rival == parent.id } >= MAX_RACERS) {
            throw StrategyRuleException("$MAX_RACERS variants already race ${parent.id}; wait for a result")
        }
        if (all.count { it.createdAt > now - DAY } >= EXAMS_PER_DAY) {
            throw StrategyRuleException("$EXAMS_PER_DAY exams were taken in the last 24 hours; more tries would only find luck. Continue tomorrow")
        }
    }

    private fun exam(
        sample: Sample,
        diagnostics: StrategyDiagnostics,
    ): StrategyExam {
        val practice = sample.practice(sample.trades)
        val sealed = sample.sealed(sample.trades)
        return StrategyExam(
            from = sample.from,
            sealedFrom = sample.sealedFrom,
            to = sample.to,
            practice = StrategyScore.of(practice),
            sealed = StrategyScore.of(sealed),
            anyEntryR = sample.anyEntry(sealed, sample::sealed),
            practiceCurve = StrategyScore.curve(practice),
            sealedCurve = StrategyScore.curve(sealed),
            diagnostics = diagnostics,
        )
    }

    /** An active strategy that already takes most of the trades [code] would take. */
    private fun sameTrades(
        code: StrategyCode,
        sample: Sample,
        all: List<Strategy>,
    ): Strategy? =
        all.filter { it.active && it.plan.timeframe == code.plan.timeframe }.firstOrNull { other ->
            val shared = other.symbols.filter { it in sample.symbols }
            if (shared.isEmpty()) return@firstOrNull false
            val known = sample(StrategyCode.of(other.plan), shared).trades.groupBy { it.symbol to it.side }
            val step = code.plan.timeframe.millis
            val same =
                sample.trades.count { t -> known[t.symbol to t.side].orEmpty().any { abs(it.entryAt - t.entryAt) <= step } }
            same >= SAME_SHARE * sample.trades.size
        }

    /** Entry lifetime affects future exchange orders only. Keep the examined exits and results intact. */
    @Synchronized
    internal fun setEntryWait(
        id: String,
        minutes: Int,
    ): Strategy? {
        require(minutes >= LimitEntry.MIN_WAIT_MINUTES)
        val current = store.strategies().firstOrNull { it.id == id && it.active } ?: return null
        val updated = current.copy(plan = current.plan.copy(waitMinutes = minutes))
        store.saveStrategy(updated)
        return updated
    }

    /** Ends an active strategy by hand; its trades and history stay. Null when there is none with this id. */
    @Synchronized
    fun retire(
        id: String,
        kind: StrategyStepKind,
        note: String? = null,
    ): Strategy? {
        require(StrategyJudge.statusAfter(kind) == StrategyStatus.RETIRED)
        val all = store.strategies()
        val strategy = all.firstOrNull { it.id == id && it.active } ?: return null
        if (kind == StrategyStepKind.RETIRED_BY_AGENT && all.any { it.racing && it.lineage?.rival == id }) {
            throw StrategyRuleException("variants race $id and that race decides; retire the variants first if it must end now")
        }
        val live = StrategyScore.of(store.strategyTrades(id))
        return advance(strategy, StrategyStep(clock(), kind, live.trades, live.avgR, note?.trim()?.takeIf { it.isNotEmpty() }))
    }

    /**
     * Records what the live candles brought and takes the step the live trades call for, if any. A strategy that was ended
     * meanwhile gets no more trades. A variant is judged against its incumbent instead of alone.
     */
    @Synchronized
    internal fun judge(
        id: String,
        judged: Map<String, Long>,
        trades: List<StrategyTrade>,
    ): Strategy? {
        // An app that died between ending an incumbent and seating its successor continues here.
        reseat()
        val all = store.strategies()
        val strategy = all.firstOrNull { it.id == id && it.active }?.let { it.copy(judged = it.judged + judged) } ?: return null
        store.saveStrategyTrades(trades)
        val live = store.strategyTrades(id)
        val exams = StrategyJudge.examsAround(strategy, all)
        val rival = if (strategy.racing) all.first { it.id == strategy.lineage?.rival } else null
        val step =
            if (rival == null) {
                StrategyJudge.next(strategy, live, exams, clock())
            } else {
                StrategyRace.next(strategy, rival, live, store.strategyTrades(rival.id), exams, clock())
            }
        if (step != null && step.kind != StrategyStepKind.TOOK_OVER) return advance(strategy, step)
        store.saveStrategy(strategy)
        if (step == null || rival == null) return strategy
        val end = StrategyScore.of(store.strategyTrades(rival.id))
        advance(rival, StrategyStep(step.at, StrategyStepKind.REPLACED, end.trades, end.avgR, strategy.name), id to step)
        val seated = store.strategies().first { it.id == id }
        // A variant that ends a proven incumbent carries its own proof, so the place is not left empty for a candle.
        return StrategyJudge.next(seated, live, exams, clock())?.let { advance(seated, it) } ?: seated
    }

    /**
     * Gives every variant whose incumbent has ended a new place. The [winner] of a race, or else the oldest variant, takes the
     * family's seat; the others race that one from now on, which counts as a new try for each of them.
     */
    private fun reseat(winner: Pair<String, StrategyStep>? = null) {
        val all = store.strategies()
        val active = all.filter { it.active }
        val orphans = active.filter { v -> v.racing && active.none { it.id == v.lineage?.rival } }.sortedBy { it.createdAt }
        for ((family, variants) in orphans.groupBy { it.family }) {
            val seat =
                active.firstOrNull { it.family == family && !it.racing } ?: run {
                    val heir = variants.firstOrNull { it.id == winner?.first } ?: variants.first()
                    val live = StrategyScore.of(store.strategyTrades(heir.id))
                    val step =
                        winner?.second?.takeIf { heir.id == winner.first }
                            ?: StrategyStep(clock(), StrategyStepKind.INHERITED, live.trades, live.avgR)
                    advance(heir.copy(lineage = heir.lineage?.copy(rival = null)), step)
                }
            var trial = lastTrial(family, all)
            variants.filter { it.id != seat.id }.forEach {
                store.saveStrategy(it.copy(lineage = it.lineage?.copy(trial = ++trial, rival = seat.id, from = clock())))
            }
        }
    }

    private fun lastTrial(
        family: String,
        all: List<Strategy>,
    ): Int = all.filter { it.family == family }.maxOfOrNull { it.lineage?.trial ?: 0 } ?: 0

    private fun advance(
        strategy: Strategy,
        step: StrategyStep,
        winner: Pair<String, StrategyStep>? = null,
    ): Strategy {
        val next = strategy.copy(status = StrategyJudge.statusAfter(step.kind), steps = strategy.steps + step)
        store.saveStrategy(next)
        if (!next.active) {
            // Nobody follows these any more, so they must not look open for ever.
            val open = store.strategyTrades(next.id).filter { it.open }
            store.saveStrategyTrades(open.map { it.copy(exitAt = step.at, reason = StrategyExit.UNKNOWN) })
        }
        onStep(next, step)
        if (!next.active) reseat(winner)
        return next
    }

    private fun sample(
        code: StrategyCode,
        symbols: List<String>,
    ): Sample {
        val wanted = symbols.map { it.trim().uppercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct()
        if (wanted.isEmpty()) throw StrategyRuleException("no coins to test on; give symbols or fill the watchlist")
        if (wanted.size > MAX_COINS) throw StrategyRuleException("at most $MAX_COINS coins")
        val tf = code.plan.timeframe
        val count = HISTORY.getValue(tf)
        val runs = wanted.associateWith { known(it, tf, count)?.bars }
        val longest = runs.values.maxOfOrNull { it?.size ?: 0 } ?: 0
        val usable = runs.values.filterNotNull().filter { it.size >= longest * MIN_SHARE && it.size > code.warmUp + MIN_BARS }
        if (usable.isEmpty()) throw StrategyRuleException("not enough candle history for ${wanted.joinToString()} on ${tf.binance}")
        val bitcoin =
            if (code.readsBitcoin) {
                runs[BITCOIN] ?: known(BITCOIN, tf, count)?.bars ?: throw StrategyRuleException("Bitcoin's candles are not available now")
            } else {
                null
            }
        val from = usable.minOf { it.time[code.warmUp] }
        val to = usable.maxOf { it.time.last() } + tf.millis
        val cost = fee()
        val sides = listOfNotNull(Side.LONG.takeIf { code.long != null }, Side.SHORT.takeIf { code.short != null })

        fun play(
            plan: StrategyPlan,
            signals: (Bars) -> Signals,
        ) = usable.flatMap { StrategySimulator.run("", plan, it, signals(it), cost, after = it.time[code.warmUp - 1]) }
        // The regime filter is part of the rule, so entering at any moment knows nothing of it.
        val anyMoment = code.plan.copy(regimes = emptyList())
        return Sample(
            trades = play(code.plan) { Signals.of(code, it, bitcoin) },
            markets = usable,
            alternate = {
                play(code.plan.copy(adaptiveExits = !code.plan.adaptiveExits)) { Signals.of(code, it, bitcoin) }
            },
            always = sides.associateWith { side -> play(anyMoment) { Signals.always(side, it) } },
            symbols = usable.map { it.symbol },
            missing = wanted - usable.map { it.symbol }.toSet(),
            from = from,
            sealedFrom = from + ((to - from) * OPEN_SHARE).toLong(),
            to = to,
        )
    }

    /** Null when the exchange does not know the coin; other failures are the caller's. */
    private fun known(
        symbol: String,
        timeframe: Timeframe,
        count: Int,
    ): CandleRun? =
        try {
            history.load(symbol, timeframe, count)
        } catch (_: BinanceError.Rejected) {
            null
        }

    companion object {
        const val BITCOIN = "BTCUSDT"
        const val MAX_COINS = 8
        const val MAX_ACTIVE = 6
        const val EXAMS_PER_DAY = 4

        /** Variants that may race one incumbent at a time; each one makes the proof harder for the next. */
        const val MAX_RACERS = 2
        const val MIN_PRACTICE = 35
        const val MIN_SEALED = 15
        const val MAX_NAME = 40
        const val MAX_HOW = 200
        const val MAX_IDEA = 500
        private const val MIN_PRACTICE_Z = 1.0
        private const val OPEN_SHARE = 0.7
        private const val PERIODS = 3
        private const val SAME_SHARE = 0.7
        private const val MIN_SHARE = 0.5
        private const val MIN_BARS = 300
        private const val DAY = 24 * 60 * 60_000L

        /** Two months of 15-minute candles, six of hourly ones, a year and a half of 4-hour ones, four years of days. */
        private val HISTORY =
            mapOf(Timeframe.M15 to 6_000, Timeframe.H1 to 4_500, Timeframe.H4 to 3_300, Timeframe.D1 to 1_499)
    }
}
