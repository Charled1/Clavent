package dev.clavent.futures

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class StatsTest {
    @Test fun `a trade taken for real and on paper is one piece of evidence`() {
        fun p(
            id: String,
            kind: Kind,
        ) = Position(
            id, kind, "same", "BTCUSDT", Side.LONG, 100.0, 1.0, 95.0, 110.0, 0L, 0L, closedAt = 1L, pnl = -5.0, r = -1.0,
        )
        assertEquals(1, Stats.combinedEvidence(listOf(p("a", Kind.REAL), p("b", Kind.PAPER))).trades)
    }

    private fun position(
        id: String,
        r: Double,
        pnl: Double,
        kind: Kind = Kind.PAPER,
    ) = Position(
        id = id,
        kind = kind,
        proposalId = null,
        symbol = "BTCUSDT",
        side = Side.LONG,
        entry = 100.0,
        qty = 1.0,
        stop = 95.0,
        tp = 110.0,
        openedAt = 0L,
        lastCandleTime = 1_000L,
        closedAt = 1_000L,
        exit = 110.0,
        exitReason = ExitReason.TP,
        pnl = pnl,
        r = r,
    )

    private fun Position.spread(n: Int) = copy(openedAt = n * 86_400_000L, closedAt = n * 86_400_000L + 3_600_000L)

    @Test fun `summary of known trades`() {
        val trades = listOf(2.0, -1.0, -1.0, 3.0).mapIndexed { i, r -> position(i.toString(), r, r * 10.0) }
        val summary = Stats.summary(trades)
        assertEquals(4, summary.trades)
        assertEquals(0.5, summary.winRate, 1e-9)
        assertEquals(0.75, summary.avgR, 1e-9)
        assertEquals(2.0, summary.maxDrawdownR, 1e-9)
        assertEquals(30.0, summary.pnl, 1e-9)
    }

    @Test fun `empty summary has zero metrics`() {
        assertEquals(Summary(0, 0.0, 0.0, 0.0, 0.0), Stats.summary(emptyList()))
    }

    @Test fun `experiment with 29 trades is NotEnough`() {
        val experiment = List(29) { position("e$it", 1.0, 10.0, Kind.EXPERIMENT).spread(it) }
        val normal = List(30) { position("n$it", 0.5, 5.0, Kind.PAPER).spread(it) }
        assertEquals(Verdict.NotEnough(29), Stats.experimentVerdict(experiment, normal))
    }

    @Test fun `a higher average that one bad day explains is unclear, a lower one is Worse`() {
        val experiment =
            List(30) { position("e$it", if (it == 29) -10.0 else 2.0, if (it == 29) -100.0 else 20.0, Kind.EXPERIMENT).spread(it) }
        val normal = List(30) { position("n$it", 1.0, 10.0, Kind.PAPER).spread(it) }
        val verdict = Stats.experimentVerdict(experiment, normal) as Verdict.Unclear
        assertTrue(verdict.range.low < 0 && verdict.range.high > 0)
        assertEquals(60, verdict.next)
        assertTrue(Stats.experimentVerdict(List(30) { position("w$it", 0.5, 5.0, Kind.EXPERIMENT).spread(it) }, normal) is Verdict.Worse)
    }

    @Test fun `experiment better on both is Better`() {
        val experiment = List(30) { position("e$it", 2.0, 20.0, Kind.EXPERIMENT).spread(it) }
        val normal = List(30) { position("n$it", 1.0, 10.0, Kind.PAPER).spread(it) }
        val verdict = Stats.experimentVerdict(experiment, normal)
        assertTrue(verdict is Verdict.Better)
        verdict as Verdict.Better
        assertEquals(2.0, verdict.exp.avgR, 1e-9)
        assertEquals(1.0, verdict.normal.avgR, 1e-9)
    }

    /** G1/D6: the baseline needs the same minimum sample as the experiment. */
    @Test fun `experiment against a tiny baseline is NotEnough`() {
        val experiment = List(30) { position("e$it", 2.0, 20.0, Kind.EXPERIMENT).spread(it) }
        val normal = List(2) { position("n$it", 0.5, 5.0, Kind.PAPER).spread(it) }
        assertEquals(Verdict.NotEnough(2, baseline = true), Stats.experimentVerdict(experiment, normal))
    }

    @Test fun `baseline with 29 trades is NotEnough`() {
        val experiment = List(30) { position("e$it", 2.0, 20.0, Kind.EXPERIMENT).spread(it) }
        val normal = List(29) { position("n$it", 0.5, 5.0, Kind.PAPER).spread(it) }
        assertEquals(Verdict.NotEnough(29, baseline = true), Stats.experimentVerdict(experiment, normal))
    }

    @Test fun `real and paper never mix in summary callers`() {
        val mixed = listOf(position("real", 1.0, 10.0, Kind.REAL), position("paper", 1.0, 10.0, Kind.PAPER))
        assertThrows(IllegalArgumentException::class.java) { Stats.summary(mixed) }
        assertThrows(IllegalArgumentException::class.java) { Stats.bySetup(mixed) { "trend" } }
        assertThrows(IllegalArgumentException::class.java) { Stats.ruleHits(mixed) }
    }

    @Test fun `drawdown uses close time rather than store order`() {
        val trades =
            listOf(2.0, -1.0, -1.0, 3.0).mapIndexed { index, r ->
                position("trade-$index", r, r * 10.0).copy(closedAt = index + 1L)
            }
        assertEquals(2.0, Stats.summary(trades.reversed()).maxDrawdownR, 1e-9)
    }

    @Test fun `combined evidence admits real and paper but excludes experiment and unknown records`() {
        val known =
            listOf(
                position("real", 2.0, 20.0, Kind.REAL),
                position("paper", -1.0, -10.0, Kind.PAPER),
            )
        val excluded =
            listOf(
                position("experiment", 5.0, 50.0, Kind.EXPERIMENT),
                position("unknown", 3.0, 30.0, Kind.REAL).copy(r = null),
                position("open", 4.0, 40.0, Kind.PAPER).copy(closedAt = null),
            )
        val evidence = Stats.combinedEvidence(known + excluded)
        assertEquals(2, evidence.trades)
        assertEquals(0.5, evidence.avgR, 1e-9)
        assertEquals(10.0, evidence.pnl, 1e-9)
    }

    @Test fun `bySetup keeps each setup summary separate`() {
        val trades =
            listOf(
                position("a", 2.0, 20.0),
                position("b", -1.0, -10.0),
                position("c", 3.0, 30.0),
            )
        val bySetup = Stats.bySetup(trades) { if (it.id == "b") "reversal" else "trend" }
        assertEquals(setOf("trend", "reversal"), bySetup.keys)
        assertEquals(1.0, bySetup.getValue("trend").winRate, 1e-9)
        assertEquals(1, bySetup.getValue("reversal").trades)
    }
}
