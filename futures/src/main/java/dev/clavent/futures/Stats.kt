package dev.clavent.futures

import kotlinx.serialization.Serializable
import kotlin.math.max
import kotlin.math.sqrt

@Serializable
data class Summary(
    val trades: Int,
    val winRate: Double,
    val avgR: Double,
    val maxDrawdownR: Double,
    val pnl: Double,
)

/** One setup's scorecard row for one trade kind; [expectancy] is average P/L per trade in USDT. */
data class SetupScoreRow(
    val setup: String,
    val kind: Kind,
    val trades: Int,
    val winRate: Double,
    val avgR: Double,
    val expectancy: Double,
    val lowSample: Boolean,
)

/** The per-setup table: built on [Stats.bySetup], with a low-sample flag below [MIN_TRADES] closed trades. */
object SetupScorecard {
    const val MIN_TRADES = 10

    fun score(
        positions: List<Position>,
        kind: Kind,
    ): List<SetupScoreRow> = Stats.setupScorecard(positions, kind)
}

sealed interface Verdict {
    /** [baseline] marks the short side: the matched baseline, not the experiment, is what is missing. */
    data class NotEnough(
        val have: Int,
        val need: Int = 30,
        val baseline: Boolean = false,
    ) : Verdict

    /** Counted at [range]'s number of trades and still open: the difference may lie on either side of zero. */
    data class Unclear(
        val range: Evidence.Range,
        /** The count of the next look; null after the last one, when the two are taken as equal. */
        val next: Int?,
    ) : Verdict

    data class Worse(val range: Evidence.Range) : Verdict

    data class Better(
        val exp: Summary,
        val normal: Summary,
        val range: Evidence.Range,
    ) : Verdict
}

/**
 * What trades like this one made on average, in R, and the range the true average lies in with 95 percent confidence.
 * The range is the message: with few trades it is wide and says nothing yet.
 */
@Serializable
data class Expectation(
    val trades: Int,
    val avgR: Double,
    val low: Double,
    val high: Double,
) {
    /** Enough trades, and even the good end of the range loses. */
    val loses: Boolean get() = trades >= Stats.MIN_TRADES && high < 0.0

    companion object {
        const val MIN_TRADES = 10

        fun of(rs: List<Double>): Expectation? {
            if (rs.size < MIN_TRADES || rs.any { !it.isFinite() }) return null
            val mean = rs.average()
            val df = rs.size - 1.0
            val error = sqrt(rs.sumOf { (it - mean) * (it - mean) } / df / rs.size)
            // Student's t for 95 percent, two-sided; exact to the second digit from ten trades on.
            val t = 1.96 + 2.37 / df + 2.8 / (df * df)
            return Expectation(rs.size, mean, mean - t * error, mean + t * error)
        }

        /** Closed trades of the same setup name and side, one per decision, real ones before their virtual copy. */
        fun forSetup(
            positions: List<Position>,
            contextId: String?,
            setup: String,
            side: Side,
            portfolio: Long,
        ): Expectation? = of(alike(positions, contextId, setup, side, portfolio).mapNotNull { it.r })

        internal fun alike(
            positions: List<Position>,
            contextId: String?,
            setup: String,
            side: Side,
            portfolio: Long,
        ): List<Position> {
            if (setup.isBlank()) return emptyList()
            return Stats.decisions(
                positions.filter {
                    it.contextId == contextId && it.side == side && it.setup?.trim().equals(setup.trim(), ignoreCase = true) &&
                        (it.kind == Kind.REAL || (it.kind == Kind.PAPER && it.portfolio == portfolio)) && it.experiment == null
                },
            )
        }
    }
}

object Stats {
    fun summary(closed: List<Position>): Summary {
        requireSingleKind(closed)
        return summarizeKnown(closed.sortedWith(compareBy<Position> { it.closedAt }.thenBy { it.openedAt }.thenBy { it.id }))
    }

    fun combinedEvidence(positions: List<Position>): Summary = summarizeKnown(decisions(positions))

    fun decisions(positions: List<Position>): List<Position> {
        // One decision per proposal. Never replace an unsettled real result with its simulation.
        val eligible = positions.filter { it.kind == Kind.REAL || it.kind == Kind.PAPER }
        val real = eligible.filter { it.kind == Kind.REAL }.mapNotNull { it.proposalId?.takeIf(String::isNotBlank) }.toSet()
        val known =
            eligible.filter {
                it.hasReviewableOutcome() && (it.kind == Kind.REAL || it.proposalId !in real)
            }.sortedWith(compareBy<Position> { it.closedAt }.thenBy { it.openedAt }.thenBy { it.id })
        return known.distinctDecisions()
    }

    internal fun List<Position>.distinctDecisions(): List<Position> =
        distinctBy { it.id }.distinctBy {
            it.proposalId?.takeIf(String::isNotBlank)?.let { id -> "proposal:$id" } ?: "trade:${it.id}"
        }

    private fun summarizeKnown(closed: List<Position>): Summary {
        if (closed.isEmpty()) return Summary(0, 0.0, 0.0, 0.0, 0.0)

        val rs = closed.map { it.r ?: error("closed position ${it.id} has no R") }
        val pnls = closed.map { it.pnl ?: error("closed position ${it.id} has no PnL") }
        var cumulative = 0.0
        var peak = 0.0
        var maxDrawdown = 0.0
        for (r in rs) {
            cumulative += r
            peak = max(peak, cumulative)
            maxDrawdown = max(maxDrawdown, peak - cumulative)
        }

        return Summary(
            trades = closed.size,
            winRate = rs.count { it > 0.0 }.toDouble() / closed.size,
            avgR = rs.average(),
            maxDrawdownR = maxDrawdown,
            pnl = pnls.sum(),
        )
    }

    fun bySetup(
        closed: List<Position>,
        setupOf: (Position) -> String,
    ): Map<String, Summary> {
        requireSingleKind(closed)
        return closed.groupBy(setupOf).mapValues { (_, trades) -> summary(trades) }
    }

    /** Minimum closed trades per side before an experiment verdict means anything (G1/D6). */
    const val MIN_TRADES = 30

    /** [tries] is how many values and setups were tried for the same threshold; together they get one chance of luck. */
    fun experimentVerdict(
        experiment: List<Position>,
        normal: List<Position>,
        tries: Int = 1,
    ): Verdict {
        if (experiment.size < MIN_TRADES) return Verdict.NotEnough(experiment.size)
        // The baseline needs the same minimum sample: comparing against 1–2 trades
        // would call noise "better" (audit Stats:84).
        if (normal.size < MIN_TRADES) return Verdict.NotEnough(normal.size, baseline = true)
        val looks = Evidence.LOOKS.filter { it <= minOf(experiment.size, normal.size) }
        // The first clear look decides, as it did on the day it was taken.
        for (look in looks) {
            val range = Evidence.difference(experiment, normal, look, tries)
            if (range.low > 0.0) {
                return Verdict.Better(
                    summary(Evidence.settled(experiment).take(look)),
                    summary(Evidence.settled(normal).take(look)),
                    range,
                )
            }
            if (range.high < 0.0) return Verdict.Worse(range)
        }
        return Verdict.Unclear(Evidence.difference(experiment, normal, looks.last(), tries), Evidence.nextLook(looks.last()))
    }

    fun ruleHits(hits: List<Position>): Summary = summary(hits)

    /** Per-setup scorecard of one [kind] over its closed, known trades; expectancy is average P/L per trade (USDT). */
    fun setupScorecard(
        closed: List<Position>,
        kind: Kind,
    ): List<SetupScoreRow> {
        val known =
            closed.filter {
                it.kind == kind && it.hasReviewableOutcome() &&
                    !it.setup.isNullOrBlank()
            }
        return bySetup(known) { it.setup.orEmpty() }
            .map { (setup, summary) ->
                SetupScoreRow(
                    setup = setup,
                    kind = kind,
                    trades = summary.trades,
                    winRate = summary.winRate,
                    avgR = summary.avgR,
                    expectancy = if (summary.trades > 0) summary.pnl / summary.trades else 0.0,
                    lowSample = summary.trades < SetupScorecard.MIN_TRADES,
                )
            }.sortedWith(compareByDescending<SetupScoreRow> { it.trades }.thenBy { it.setup })
    }

    private fun requireSingleKind(positions: List<Position>) {
        val kinds = positions.map { it.kind }.distinct()
        require(kinds.size <= 1) { "real, paper, experiment and shadow statistics must not mix" }
    }
}
