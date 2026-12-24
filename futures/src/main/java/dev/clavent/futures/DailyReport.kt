package dev.clavent.futures

import dev.clavent.futures.Stats.distinctDecisions
import kotlinx.serialization.Serializable
import java.time.LocalDate
import kotlin.math.abs

/**
 * What one day's trades of one kind cost, in USDT as signed amounts (a cost is negative). Every amount is already
 * inside [DaySection.net]; a null amount means nothing is recorded, never zero.
 */
@Serializable
data class DayCosts(
    /** Commission Binance recorded for real trades. */
    val commission: Double? = null,
    /**
     * The closing fee the app booked from the fee setting when it closed the trade itself; for virtual trades the fees
     * with slippage.
     */
    val commissionEstimated: Double? = null,
    /** Trades whose commission is neither recorded nor derivable from the stored result. */
    val commissionMissing: Int = 0,
    val funding: Double? = null,
    /** Funding a virtual trade's own plan assumed. */
    val fundingEstimated: Double? = null,
    /** Trades held over a usual funding time without any funding on record. */
    val fundingMissing: Int = 0,
)

/** The trades of one [kind] only: real money (or the demo account), virtual trades and experiments never add up. */
@Serializable
data class DaySection(
    val kind: Kind,
    val opened: Int,
    /** Closed that day with a known result; [net], [wins] and [losses] count these alone. */
    val closed: Int,
    /** Closed that day with a result Binance has not confirmed. */
    val unknown: Int,
    val wins: Int,
    val losses: Int,
    val net: Double?,
    val avgR: Double?,
    val openAtEnd: Int,
    /** Still open with a part already sold; that part is not in [net]. */
    val openWithPartial: Int,
    /** Virtual trades the order gate had refused, with their share of [net]. */
    val refused: Int,
    val refusedNet: Double?,
    val costs: DayCosts,
)

/** [mistake]: something went wrong. Otherwise the trade was a candidate for not being taken at all. */
enum class DayFindingType(
    val mistake: Boolean,
) {
    LOSS_OVER_PLAN(true),
    WORSE_ENTRY(true),
    STOP_UNVERIFIED(true),
    PLAN_STEP_REFUSED(true),
    ORDER_FAILED(true),
    LOSS_LIMIT(true),
    QUICK_REENTRY(false),
    COSTS_ATE_GAIN(false),
    WARNED_LOSS(false),
}

@Serializable
data class DayFinding(
    val type: DayFindingType,
    val kind: Kind,
    val count: Int,
    /** Known results of these trades together; null when none is known. */
    val net: Double? = null,
    val symbols: List<String> = emptyList(),
)

/** A setup or an agent strategy whose newest trades lose and do worse than the ones before. */
@Serializable
data class Weakening(
    val name: String,
    /** The trades of a setup; null for an agent strategy, which runs on its own virtual trades for every account. */
    val kind: Kind? = null,
    val trades: Int = 0,
    val earlierR: Double? = null,
    val recentR: Double? = null,
    /** What the strategy judge decided that day, if anything. */
    val step: StrategyStepKind? = null,
)

enum class HypothesisType(
    val expectsGain: Boolean,
) {
    SETUP_LOSES(false),
    REENTRY_LOSES(false),
    DECLINED_WOULD_WIN(true),
    DECLINED_WOULD_LOSE(false),
    TRADES_WIN(true),
}

/** One claim about trades opened from [from] on, fixed before they exist: the sign of their average R after costs. */
@Serializable
data class Hypothesis(
    val type: HypothesisType,
    val kind: Kind,
    val setup: String? = null,
    /** The trades the claim came from. They never count in its test. */
    val basisTrades: Int = 0,
    val basisR: Double? = null,
    val from: Long,
    val needed: Int = NEEDED,
) {
    companion object {
        const val NEEDED = 5
        const val MAX_DAYS = 7
    }
}

enum class HypothesisState { OPEN, SUPPORTED, REFUTED, EXPIRED }

@Serializable
data class HypothesisCheck(
    val hypothesis: Hypothesis,
    val state: HypothesisState,
    val trades: Int,
    val avgR: Double? = null,
)

/**
 * One Istanbul day of one account (ADR-0095), counted from stored trades; no model writes any of it. It holds codes and
 * numbers, so the page words it in the app's language and the agent in the user's.
 */
@Serializable
data class DailyReport(
    /** ISO date. */
    val day: String,
    /** The account section is Binance's demo environment. */
    val demo: Boolean,
    val writtenAt: Long,
    /** Later than [writtenAt] when results confirmed afterwards changed the numbers. */
    val updatedAt: Long,
    val sections: List<DaySection>,
    val findings: List<DayFinding>,
    val weakening: List<Weakening>,
    /** Declined ideas whose virtual trade ended that day. */
    val missed: MissedReport?,
    /** Ideas of that day that were declined and have no virtual result yet. */
    val undecided: Int,
    /** How the claim of the report before did. */
    val check: HypothesisCheck? = null,
    /** The claim the coming trades test. */
    val hypothesis: Hypothesis,
) {
    val date: LocalDate get() = LocalDate.parse(day)
}

/** Everything the report reads, loaded once for all days written together. */
class DailyReportData(
    val account: ReportAccount,
    positions: List<Position>,
    proposals: List<Proposal>,
    journal: List<JournalLine>,
    val strategies: List<Strategy>,
    val strategyTrades: List<StrategyTrade>,
) {
    val contextId: String get() = account.contextId
    val positions = positions.filter { it.contextId == contextId && !it.unfilled && it.pendingUntil == null }
    val proposals = proposals.filter { it.contextId == contextId }.associateBy { it.id }
    val journal = journal.filter { it.contextId == contextId }

    /** Closes this app sent itself: their closing fee is an estimate that no later sync replaces. */
    private val ownCloses =
        this.journal
            .filter { it.event == JournalEvent.CLOSE && it.text == REAL_CLOSE_TEXT }
            .mapNotNull { line -> line.positionId?.let { it to line.at } }
            .toSet()

    fun closedByApp(p: Position): Boolean = p.kind == Kind.REAL && (p.id to p.closedAt) in ownCloses
}

private const val FUNDING_PERIOD = 8 * 3_600_000L
private const val QTY_NOISE = 1e-9

private fun Position.known() = closedAt != null && !reconciliationUnknown && pnl?.isFinite() == true

/** A decision of the normal strategy: not an experiment, not one the order gate had refused. */
private fun Position.normal() = (kind == Kind.REAL || kind == Kind.PAPER) && experiment == null && !ruleBlocked

/** Part of the trade was sold before it closed. */
private fun Position.sold() = originalQty != null && originalQty > qty + QTY_NOISE

/** What the price move alone made, before any cost. */
private fun Position.move(exit: Double) = (exit - entry) * qty * (if (side == Side.LONG) 1 else -1)

/** Most contracts pay funding every eight hours; a trade held over such a moment should have some on record. */
private fun Position.overFunding() = Math.floorDiv(closedAt!!, FUNDING_PERIOD) > Math.floorDiv(openedAt, FUNDING_PERIOD)

/** The sum of the known amounts, null when none is known. */
private fun <T> List<T>.total(amount: (T) -> Double?): Double? = mapNotNull(amount).takeIf { it.isNotEmpty() }?.sum()

/** Pure: the same stored trades always give the same report. */
object DailyReportBuilder {
    private const val HOUR = 3_600_000L
    const val REENTRY_MS = HOUR

    /** Fees and slippage take a stopped trade a little past 1R; only a clearly larger loss is a finding. */
    const val OVER_PLAN_R = -1.25
    const val WORSE_ENTRY_BPS = 10.0
    private const val BPS = 10_000

    /** Trades on each side of a weakening comparison. */
    const val HALF = 10
    private const val MIN_DECLINED = 3
    private const val MIN_REENTRIES = 2
    private const val SHOWN = 4
    private const val MAX_ROWS = 6
    private val OWN = setOf(Kind.REAL, Kind.PAPER)
    private val WEAK_STEPS =
        setOf(StrategyStepKind.WEAKENED, StrategyStepKind.RETIRED_LOSS, StrategyStepKind.RETIRED_DRAWDOWN)

    fun startOf(day: LocalDate): Long = day.atStartOfDay(TradingDay.ZONE).toInstant().toEpochMilli()

    /** The report of [day] as of [now], or null for a day on which nothing happened. */
    fun build(
        data: DailyReportData,
        day: LocalDate,
        paperResetAt: Long,
        previous: Hypothesis?,
        now: Long,
    ): DailyReport? {
        val end = startOf(day.plusDays(1))
        val view = DayView(data, startOf(day), end, portfolio(data.positions, end, paperResetAt))
        val sections = listOf(Kind.REAL, Kind.PAPER, Kind.EXPERIMENT).mapNotNull(view::section)
        val findings = Findings(view).all()
        val trends = Trends(view)
        val weakening = trends.weakening()
        val missed = view.missed(view.start)
        val ideas = data.proposals.values.filter { view.inDay(it.createdAt) }
        val scanned = data.journal.any { view.inDay(it.at) && ScanSummary.parse(it) != null }
        val busy = listOf(sections, findings, weakening, ideas).any { it.isNotEmpty() }
        if (!busy && missed == null && !scanned) return null

        val check = previous?.let { check(data, it, end, paperResetAt) }
        // A claim stays until enough trades answered it; changing it every day would leave each one untested.
        val kept = check?.takeIf { it.state == HypothesisState.OPEN }?.hypothesis
        return DailyReport(
            day = day.toString(),
            demo = data.account.demo,
            writtenAt = now,
            updatedAt = now,
            sections = sections,
            findings = findings,
            weakening = weakening,
            missed = missed,
            undecided = view.undecided(ideas),
            check = check,
            hypothesis = kept ?: trends.hypothesis(weakening, missed, sections),
        )
    }

    /** Judges [h] with the trades opened after it was made and closed before [end]. */
    fun check(
        data: DailyReportData,
        h: Hypothesis,
        end: Long,
        paperResetAt: Long,
    ): HypothesisCheck {
        val rs = Trends(DayView(data, h.from, end, portfolio(data.positions, end, paperResetAt))).answers(h)
        val avg = if (rs.trades == 0) null else rs.avgR
        val expires = startOf(TradingDay.dayOf(h.from).plusDays(Hypothesis.MAX_DAYS.toLong()))
        val state =
            when {
                avg != null && rs.trades >= h.needed -> {
                    val held = if (h.type.expectsGain) avg > 0 else avg < 0
                    if (held) HypothesisState.SUPPORTED else HypothesisState.REFUTED
                }
                end >= expires -> HypothesisState.EXPIRED
                else -> HypothesisState.OPEN
            }
        return HypothesisCheck(h, state, rs.trades, avg)
    }

    /** The virtual portfolio in use at [end]. A reset after the day must not empty that day's report. */
    private fun portfolio(
        positions: List<Position>,
        end: Long,
        resetAt: Long,
    ): Long {
        if (resetAt < end) return resetAt
        return positions.filter { it.kind != Kind.REAL && it.portfolio < end }.maxOfOrNull { it.portfolio } ?: 0L
    }

    internal class Answers(
        val trades: Int,
        val avgR: Double,
    )

    /** The trades of one account between [start] and [end], with the virtual ones of one [portfolio]. */
    internal class DayView(
        val data: DailyReportData,
        val start: Long,
        val end: Long,
        private val portfolio: Long,
    ) {
        fun inDay(at: Long?) = at != null && at in start until end

        /** A trade that ended before a reset on the same day still ended that day. */
        val rows =
            data.positions.filter {
                it.openedAt < end && (it.kind == Kind.REAL || it.portfolio == portfolio || inDay(it.closedAt))
            }

        fun section(kind: Kind): DaySection? {
            val own = rows.filter { it.kind == kind }
            val opened = own.count { inDay(it.openedAt) }
            val (known, unknown) = own.filter { inDay(it.closedAt) }.partition { it.known() }
            val open = own.filter { it.closedAt == null || it.closedAt >= end }
            if (opened + known.size + unknown.size + open.size == 0) return null
            val refused = known.filter { it.kind != Kind.REAL && it.ruleBlocked }
            return DaySection(
                kind = kind,
                opened = opened,
                closed = known.size,
                unknown = unknown.size,
                wins = known.count { it.pnl!! > 0 },
                losses = known.count { it.pnl!! < 0 },
                net = known.total { it.pnl },
                avgR = known.mapNotNull { it.r?.takeIf(Double::isFinite) }.takeIf { it.isNotEmpty() }?.average(),
                openAtEnd = open.size,
                openWithPartial = open.count { it.closedAt == null && it.sold() },
                refused = refused.size,
                refusedNet = refused.total { it.pnl },
                costs = Costs(data).sum(known),
            )
        }

        fun proposalOf(p: Position): Proposal? {
            val proposal = data.proposals[p.proposalId]
            return proposal?.takeIf { it.symbol == p.symbol && it.side == p.side }
        }

        /** The same coin and side opened again within an hour of losing on it. */
        fun reentries(): List<Position> {
            val lost = rows.filter { it.normal() && it.known() && it.pnl!! < 0 }
            return rows.filter { p ->
                p.normal() && inDay(p.openedAt) &&
                    lost.any {
                        it.id != p.id && it.kind == p.kind && it.symbol == p.symbol && it.side == p.side &&
                            it.closedAt!! in p.openedAt - REENTRY_MS..p.openedAt
                    }
            }
        }

        /** Trades with a comparable result that ended before [end], oldest first, each decision once. */
        fun settled(kind: Kind) =
            rows
                .filter { it.kind == kind && it.normal() && it.hasReviewableOutcome() && it.closedAt!! < end }
                .sortedWith(compareBy<Position> { it.closedAt }.thenBy { it.id })
                .distinctDecisions()

        /** Declined ideas from [since] on (by when their virtual trade opened or closed) with a result before [end]. */
        fun missed(
            since: Long,
            openedSince: Long = Long.MIN_VALUE,
        ): MissedReport? {
            val ended =
                data.positions.filter {
                    it.kind == Kind.REAL ||
                        (it.closedAt != null && it.closedAt in since until end && it.openedAt >= openedSince)
                }
            return MissedOpportunities.report(ended, data.proposals.values.toList(), data.contextId, end - 1, portfolio)
        }

        fun undecided(ideas: List<Proposal>): Int {
            val real = data.positions.filter { it.kind == Kind.REAL }.mapNotNull { it.proposalId }.toSet()
            val answered =
                rows
                    .filter { it.kind != Kind.REAL && it.hasReviewableOutcome() && it.closedAt!! < end }
                    .mapNotNull { it.proposalId }
                    .toSet()
            return ideas.count { MissedOpportunities.eligible(it) && it.id !in real && it.id !in answered }
        }
    }

    /** What trades cost, from what Binance recorded or the simulation charged; never from today's fee setting. */
    internal class Costs(
        private val data: DailyReportData,
    ) {
        fun sum(known: List<Position>): DayCosts {
            val costs = known.map { of(it) }
            return DayCosts(
                commission = costs.total { it.commission },
                commissionEstimated = costs.total { it.commissionEstimated },
                commissionMissing = costs.sumOf { it.commissionMissing },
                funding = costs.total { it.funding },
                fundingEstimated = costs.total { it.fundingEstimated },
                fundingMissing = costs.sumOf { it.fundingMissing },
            )
        }

        fun of(p: Position): DayCosts = if (p.kind == Kind.REAL) real(p) else paper(p)

        private fun real(p: Position): DayCosts {
            val recorded = p.commissionNet.takeIf { it != 0.0 }
            val byApp = data.closedByApp(p)
            // The net the app booked leaves exactly its closing fee once the price move and the synced income are out.
            val estimated =
                p.exit?.takeIf { byApp && !p.sold() && p.localCloseVersion == 0 }?.let { exit ->
                    (p.pnl!! - p.move(exit) - p.commissionNet - p.fundingNet).takeIf { it < 0 }
                }
            val missing = if (byApp) estimated == null else recorded == null
            return DayCosts(
                commission = recorded,
                commissionEstimated = estimated,
                commissionMissing = if (missing) 1 else 0,
                funding = p.fundingNet.takeIf { it != 0.0 },
                fundingMissing = if (p.fundingNet == 0.0 && p.overFunding()) 1 else 0,
            )
        }

        /** What the simulation itself charged, taken from its stored result. */
        private fun paper(p: Position): DayCosts {
            val real = p.fundedUntil != null
            val carry = if (real) p.fundingNet else p.management?.let { -it.estimatedCarry(p, p.closedAt!!) }
            val total =
                p.exit?.takeIf { !p.sold() }?.let { exit ->
                    p.pnl!! - p.move(exit / (1 - (if (p.side == Side.LONG) 1 else -1) * PaperEngine.SLIPPAGE))
                }
            return DayCosts(
                commissionEstimated = total?.let { it - (carry ?: 0.0) },
                commissionMissing = if (total == null) 1 else 0,
                funding = carry?.takeIf { real && it != 0.0 },
                fundingEstimated = carry?.takeIf { !real && total != null && it != 0.0 },
                fundingMissing = if (!real && p.overFunding() && (carry == null || total == null)) 1 else 0,
            )
        }
    }

    /** Mistakes and trades that need not have been taken. */
    internal class Findings(
        private val view: DayView,
    ) {
        private val costs = Costs(view.data)

        fun all(): List<DayFinding> =
            (perKind() + account())
                .sortedWith(compareBy({ !it.type.mistake }, { it.type.ordinal }, { it.kind.ordinal }))

        private fun perKind(): List<DayFinding> {
            val trades = view.rows.filter { it.normal() }
            val closed = trades.filter { view.inDay(it.closedAt) && it.known() }
            val real = trades.filter { it.kind == Kind.REAL && (it.closedAt ?: view.end) >= view.start }
            return listOf(
                DayFindingType.LOSS_OVER_PLAN to closed.filter { (it.r ?: 0.0) <= OVER_PLAN_R },
                DayFindingType.WORSE_ENTRY to real.filter { view.inDay(it.openedAt) && worseEntry(it) },
                DayFindingType.STOP_UNVERIFIED to real.filter { !it.stopKnown },
                DayFindingType.PLAN_STEP_REFUSED to real.filter { it.planFailure != null },
                DayFindingType.QUICK_REENTRY to view.reentries(),
                DayFindingType.COSTS_ATE_GAIN to closed.filter { it.pnl!! <= 0 && (beforeCosts(it) ?: 0.0) > 0 },
                DayFindingType.WARNED_LOSS to closed.filter { it.pnl!! < 0 && warned(it) },
            ).flatMap { (type, found) -> found.groupBy { it.kind }.map { (kind, own) -> finding(type, kind, own) } }
        }

        /** What went wrong for the account as a whole rather than in one trade. */
        private fun account(): List<DayFinding> {
            val failed =
                view.data.proposals.values
                    .filter { it.status == ProposalStatus.FAILED && view.inDay(it.createdAt) }
            val limited = view.data.journal.any { it.event == JournalEvent.LOSS_LIMIT && view.inDay(it.at) }
            return listOfNotNull(
                failed.takeIf { it.isNotEmpty() }?.let { f ->
                    DayFinding(
                        DayFindingType.ORDER_FAILED,
                        Kind.REAL,
                        f.size,
                        symbols = f.map { it.symbol }.distinct().sorted().take(SHOWN),
                    )
                },
                DayFinding(DayFindingType.LOSS_LIMIT, Kind.REAL, 1).takeIf { limited },
            )
        }

        private fun finding(
            type: DayFindingType,
            kind: Kind,
            trades: List<Position>,
        ) = DayFinding(
            type,
            kind,
            trades.size,
            trades.filter { it.known() && it.closedAt!! < view.end }.total { it.pnl },
            trades.map { it.symbol }.distinct().sorted().take(SHOWN),
        )

        private fun beforeCosts(p: Position): Double? {
            val c = costs.of(p)
            if (c.commissionMissing > 0) return null
            return p.pnl!! - listOfNotNull(c.commission, c.commissionEstimated, c.funding, c.fundingEstimated).sum()
        }

        private fun warned(p: Position) = view.proposalOf(p)?.gate?.warnings.orEmpty().isNotEmpty()

        /** Filled clearly worse than planned, measured in hundredths of a percent. */
        private fun worseEntry(p: Position): Boolean {
            val planned = view.proposalOf(p)?.entry?.takeIf { it > 0 } ?: return false
            return (if (p.side == Side.LONG) 1 else -1) * (p.entry / planned - 1) * BPS >= WORSE_ENTRY_BPS
        }
    }

    /** Weakening setups and strategies, and the claim the coming trades test. */
    internal class Trends(
        private val view: DayView,
    ) {
        fun weakening(): List<Weakening> =
            (setups() + strategies())
                .sortedWith(compareBy<Weakening> { it.recentR ?: 0.0 }.thenBy { it.name })
                .take(MAX_ROWS)

        private fun setups() =
            OWN.flatMap { kind ->
                view
                    .settled(kind)
                    .filter { !it.setup.isNullOrBlank() }
                    .groupBy { it.setup!!.trim().lowercase() }
                    .filterValues { trades -> trades.any { view.inDay(it.closedAt) } }
                    .mapNotNull { (_, trades) -> fading(trades.last().setup!!.trim(), kind, trades.map { it.r!! }) }
            }

        private fun strategies(): List<Weakening> {
            val byStrategy =
                view.data.strategyTrades
                    .filter { it.counts && it.exitAt!! < view.end }
                    .sortedBy { it.exitAt }
                    .groupBy { it.strategyId }
            return view.data.strategies.mapNotNull { s ->
                val step = s.steps.lastOrNull { view.inDay(it.at) && it.kind in WEAK_STEPS }
                val trades = byStrategy[s.id].orEmpty()
                val ended = s.endedAt?.let { it < view.start } ?: false
                val active = !ended && trades.any { it.exitAt!! >= view.start }
                val fading = if (active) fading(s.name, null, trades.map { it.r }) else null
                when {
                    fading != null -> fading.copy(step = step?.kind)
                    step != null -> Weakening(s.name, trades = trades.size, step = step.kind)
                    else -> null
                }
            }
        }

        private fun fading(
            name: String,
            kind: Kind?,
            rs: List<Double>,
        ): Weakening? {
            if (rs.size < 2 * HALF) return null
            val recent = rs.takeLast(HALF).average()
            val earlier = rs.dropLast(HALF).takeLast(HALF).average()
            return if (recent < 0 && recent < earlier) Weakening(name, kind, rs.size, earlier, recent) else null
        }

        fun hypothesis(
            weakening: List<Weakening>,
            missed: MissedReport?,
            sections: List<DaySection>,
        ): Hypothesis = setupClaim(weakening) ?: reentryClaim() ?: declinedClaim(missed) ?: baseline(sections)

        private fun setupClaim(weakening: List<Weakening>) =
            weakening.filter { it.kind != null }.minByOrNull { it.kind!!.ordinal }?.let {
                Hypothesis(HypothesisType.SETUP_LOSES, it.kind!!, it.name, HALF, it.recentR, view.end)
            }

        private fun reentryClaim(): Hypothesis? {
            val again =
                view.reentries().filter { it.hasReviewableOutcome() && it.closedAt!! < view.end }.groupBy { it.kind }
            return OWN
                .firstNotNullOfOrNull { kind ->
                    again[kind]?.takeIf { rows -> rows.size >= MIN_REENTRIES && rows.sumOf { it.r!! } < 0 }
                }?.let { rows ->
                    val avg = rows.map { it.r!! }.average()
                    Hypothesis(HypothesisType.REENTRY_LOSES, rows.first().kind, null, rows.size, avg, view.end)
                }
        }

        private fun declinedClaim(missed: MissedReport?) =
            missed?.total?.takeIf { it.trades >= MIN_DECLINED && abs(it.avgR) > 0 }?.let {
                val type = if (it.avgR > 0) HypothesisType.DECLINED_WOULD_WIN else HypothesisType.DECLINED_WOULD_LOSE
                Hypothesis(type, Kind.SHADOW, null, it.trades, it.avgR, view.end)
            }

        private fun baseline(sections: List<DaySection>): Hypothesis {
            val kind = OWN.firstOrNull { k -> sections.any { it.kind == k && it.closed > 0 } } ?: Kind.PAPER
            val day = view.settled(kind).filter { view.inDay(it.closedAt) }
            val avg = day.takeIf { it.isNotEmpty() }?.map { it.r!! }?.average()
            return Hypothesis(HypothesisType.TRADES_WIN, kind, null, day.size, avg, view.end)
        }

        /** The trades that answer [h]: opened at or after the view's start only, so its own basis never confirms it. */
        fun answers(h: Hypothesis): Answers {
            if (h.type == HypothesisType.DECLINED_WOULD_WIN || h.type == HypothesisType.DECLINED_WOULD_LOSE) {
                val total = view.missed(view.start, openedSince = view.start)?.total
                return Answers(total?.trades ?: 0, total?.avgR ?: 0.0)
            }
            val again =
                if (h.type == HypothesisType.REENTRY_LOSES) view.reentries().map { it.id }.toSet() else emptySet()
            val rs =
                view
                    .settled(h.kind)
                    .filter { it.openedAt >= view.start }
                    .filter {
                        when (h.type) {
                            HypothesisType.SETUP_LOSES -> it.setup.orEmpty().trim().equals(h.setup, ignoreCase = true)
                            HypothesisType.REENTRY_LOSES -> it.id in again
                            else -> true
                        }
                    }.map { it.r!! }
            return Answers(rs.size, if (rs.isEmpty()) 0.0 else rs.average())
        }
    }
}
